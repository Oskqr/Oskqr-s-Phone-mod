package dev.handset.client;

/** Where encoded audio/video goes: a one-to-one call or a group call. */
interface MediaSender {
	boolean send(byte kind, byte[] data);
}
