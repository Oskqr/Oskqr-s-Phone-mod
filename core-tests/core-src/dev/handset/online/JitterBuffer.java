package dev.handset.online;

import java.util.TreeMap;

/**
 * Reorders and paces incoming audio packets. 16-bit sequence numbers wrap around, so they are extended to a
 * running counter first. The caller polls once per 20 ms frame and gets either a packet, a "lost" signal
 * (the next one has not arrived but later ones have: conceal it), or "wait" (nothing buffered: play silence).
 */
public final class JitterBuffer<T> {
	public enum State { DATA, LOST, WAIT }

	public record Result<T>(State state, T packet) {
	}

	private final TreeMap<Long, T> packets = new TreeMap<>();
	private final int prefill;
	private final int maxDepth;
	private long highest = -1;
	private long next;
	private boolean primed;

	public JitterBuffer(int prefill, int maxDepth) {
		if (prefill < 1 || maxDepth < prefill) throw new IllegalArgumentException("bad sizes");
		this.prefill = prefill;
		this.maxDepth = maxDepth;
	}

	public synchronized void offer(int seq16, T packet) {
		long ext;
		if (highest < 0) {
			ext = seq16 & 0xFFFF;
		} else {
			int diff = (short) ((seq16 & 0xFFFF) - (int) (highest & 0xFFFF));
			ext = highest + diff;
		}
		if (ext < 0) return;
		if (primed && ext < next) return; // too late to be useful
		if (ext > highest) highest = ext;
		packets.putIfAbsent(ext, packet);
		while (packets.size() > maxDepth) { // we are falling behind: skip ahead
			packets.pollFirstEntry();
			if (primed) next = packets.firstKey();
		}
	}

	public synchronized Result<T> poll() {
		if (!primed) {
			if (packets.size() < prefill) return new Result<>(State.WAIT, null);
			primed = true;
			next = packets.firstKey();
		}
		T p = packets.remove(next);
		if (p != null) {
			next++;
			return new Result<>(State.DATA, p);
		}
		if (!packets.isEmpty() && packets.firstKey() > next) {
			next++;
			return new Result<>(State.LOST, null);
		}
		primed = false; // ran dry: rebuffer before playing again
		return new Result<>(State.WAIT, null);
	}

	public synchronized int size() {
		return packets.size();
	}

	public synchronized void clear() {
		packets.clear();
		highest = -1;
		primed = false;
	}
}
