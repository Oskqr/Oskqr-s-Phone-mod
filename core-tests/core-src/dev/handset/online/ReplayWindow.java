package dev.handset.online;

/** Sliding window that accepts each sequence number once and rejects anything too old. */
public final class ReplayWindow {
	private static final int WINDOW = 64;
	private long max = -1;
	private long bitmap;

	public boolean fresh(long seq) {
		if (max < 0 || seq > max) return true;
		long behind = max - seq;
		return behind < WINDOW && (bitmap & (1L << behind)) == 0;
	}

	/** Call only after the frame's authentication tag verified. */
	public void markSeen(long seq) {
		if (max < 0) {
			max = seq;
			bitmap = 1L;
		} else if (seq > max) {
			long shift = seq - max;
			bitmap = shift >= WINDOW ? 0 : bitmap << shift;
			bitmap |= 1L;
			max = seq;
		} else {
			bitmap |= 1L << (max - seq);
		}
	}
}
