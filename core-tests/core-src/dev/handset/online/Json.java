package dev.handset.online;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Small strict JSON reader/writer so the core library needs no dependencies. */
public final class Json {
	private static final int MAX_DEPTH = 32;

	private Json() {
	}

	public static Object parse(String s) {
		Parser p = new Parser(s);
		Object v = p.value(0);
		p.skipWs();
		if (p.i != s.length()) throw p.error("trailing data");
		return v;
	}

	@SuppressWarnings("unchecked")
	public static Map<String, Object> parseObject(String s) {
		Object v = parse(s);
		if (!(v instanceof Map)) throw new IllegalArgumentException("expected a JSON object");
		return (Map<String, Object>) v;
	}

	public static Map<String, Object> map(Object... kv) {
		Map<String, Object> m = new LinkedHashMap<>();
		for (int i = 0; i + 1 < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
		return m;
	}

	public static String stringify(Object o) {
		StringBuilder sb = new StringBuilder();
		write(sb, o);
		return sb.toString();
	}

	private static void write(StringBuilder sb, Object o) {
		if (o == null) {
			sb.append("null");
		} else if (o instanceof String s) {
			quote(sb, s);
		} else if (o instanceof Boolean || o instanceof Long || o instanceof Integer) {
			sb.append(o);
		} else if (o instanceof Number n) {
			double d = n.doubleValue();
			if (Double.isNaN(d) || Double.isInfinite(d)) throw new IllegalArgumentException("non-finite number");
			sb.append(n);
		} else if (o instanceof Map<?, ?> m) {
			sb.append('{');
			boolean first = true;
			for (Map.Entry<?, ?> e : m.entrySet()) {
				if (!first) sb.append(',');
				first = false;
				quote(sb, (String) e.getKey());
				sb.append(':');
				write(sb, e.getValue());
			}
			sb.append('}');
		} else if (o instanceof List<?> l) {
			sb.append('[');
			for (int i = 0; i < l.size(); i++) {
				if (i > 0) sb.append(',');
				write(sb, l.get(i));
			}
			sb.append(']');
		} else {
			throw new IllegalArgumentException("unsupported type " + o.getClass());
		}
	}

	private static void quote(StringBuilder sb, String s) {
		sb.append('"');
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			switch (c) {
				case '"' -> sb.append("\\\"");
				case '\\' -> sb.append("\\\\");
				case '\n' -> sb.append("\\n");
				case '\r' -> sb.append("\\r");
				case '\t' -> sb.append("\\t");
				default -> {
					if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
					else sb.append(c);
				}
			}
		}
		sb.append('"');
	}

	private static final class Parser {
		final String s;
		int i;

		Parser(String s) {
			this.s = s;
		}

		IllegalArgumentException error(String msg) {
			return new IllegalArgumentException("JSON: " + msg + " at " + i);
		}

		void skipWs() {
			while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\n' || s.charAt(i) == '\r' || s.charAt(i) == '\t')) i++;
		}

		Object value(int depth) {
			if (depth > MAX_DEPTH) throw error("too deep");
			skipWs();
			if (i >= s.length()) throw error("unexpected end");
			char c = s.charAt(i);
			switch (c) {
				case '{': return object(depth);
				case '[': return array(depth);
				case '"': return string();
				case 't': return literal("true", Boolean.TRUE);
				case 'f': return literal("false", Boolean.FALSE);
				case 'n': return literal("null", null);
				default: return number();
			}
		}

		Object literal(String word, Object value) {
			if (!s.startsWith(word, i)) throw error("bad literal");
			i += word.length();
			return value;
		}

		Map<String, Object> object(int depth) {
			Map<String, Object> m = new LinkedHashMap<>();
			i++;
			skipWs();
			if (i < s.length() && s.charAt(i) == '}') {
				i++;
				return m;
			}
			while (true) {
				skipWs();
				if (i >= s.length() || s.charAt(i) != '"') throw error("expected key");
				String k = string();
				skipWs();
				if (i >= s.length() || s.charAt(i) != ':') throw error("expected ':'");
				i++;
				m.put(k, value(depth + 1));
				skipWs();
				if (i >= s.length()) throw error("unterminated object");
				char c = s.charAt(i++);
				if (c == '}') return m;
				if (c != ',') throw error("expected ',' or '}'");
			}
		}

		List<Object> array(int depth) {
			List<Object> l = new ArrayList<>();
			i++;
			skipWs();
			if (i < s.length() && s.charAt(i) == ']') {
				i++;
				return l;
			}
			while (true) {
				l.add(value(depth + 1));
				skipWs();
				if (i >= s.length()) throw error("unterminated array");
				char c = s.charAt(i++);
				if (c == ']') return l;
				if (c != ',') throw error("expected ',' or ']'");
			}
		}

		String string() {
			StringBuilder sb = new StringBuilder();
			i++;
			while (true) {
				if (i >= s.length()) throw error("unterminated string");
				char c = s.charAt(i++);
				if (c == '"') return sb.toString();
				if (c < 0x20) throw error("control character in string");
				if (c != '\\') {
					sb.append(c);
					continue;
				}
				if (i >= s.length()) throw error("bad escape");
				char e = s.charAt(i++);
				switch (e) {
					case '"' -> sb.append('"');
					case '\\' -> sb.append('\\');
					case '/' -> sb.append('/');
					case 'b' -> sb.append('\b');
					case 'f' -> sb.append('\f');
					case 'n' -> sb.append('\n');
					case 'r' -> sb.append('\r');
					case 't' -> sb.append('\t');
					case 'u' -> {
						if (i + 4 > s.length()) throw error("bad unicode escape");
						try {
							sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
						} catch (NumberFormatException ex) {
							throw error("bad unicode escape");
						}
						i += 4;
					}
					default -> throw error("bad escape");
				}
			}
		}

		Object number() {
			int start = i;
			if (i < s.length() && s.charAt(i) == '-') i++;
			boolean isFloat = false;
			while (i < s.length()) {
				char c = s.charAt(i);
				if (c >= '0' && c <= '9') {
					i++;
				} else if (c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') {
					isFloat = true;
					i++;
				} else {
					break;
				}
			}
			if (start == i) throw error("unexpected character");
			String t = s.substring(start, i);
			try {
				if (!isFloat) return Long.parseLong(t);
				double d = Double.parseDouble(t);
				if (Double.isNaN(d) || Double.isInfinite(d)) throw error("bad number");
				return d;
			} catch (NumberFormatException ex) {
				throw error("bad number");
			}
		}
	}
}
