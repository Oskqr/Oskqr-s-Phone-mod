# Audit of strenthphone-0.1.1 (Minecraft 26.2)

Method: static analysis only. I read every string constant in all classes, disassembled the network client and
transport, and checked for risky APIs. I did not run the mod and did not fully decompile every class, so this is
"no evidence of malicious behaviour found", not a proof of safety.

## Not found
Process execution, environment-variable reads, reading launcher/account files, file-system crawling, class loading
or downloading code, reflection tricks, clipboard reads. Player coordinates, biome and the server address are not
sent to the relay. The bundled Opus library is the genuine Concentus 1.0.2 package layout.

## Minecraft access token (the thing most worth checking)
It is used in exactly three places, all local calls to Mojang: a validity check, `sessionService.joinServer(...)`, and
`createUserApiService(token).getKeyPair()`. It is not put into any request to the relay. This is the standard pattern.

## Concerns
1. Phones home automatically. The mod connects to the author's relay on startup, with no opt-in, sending your UUID,
   username and IP address.
2. Hidden fallback host. Besides the Cloudflare Workers address it contains `api.legacy-mc.xyz`, a differently owned,
   innocuous-looking domain.
3. Bypasses the system DNS. It resolves that host through Cloudflare (1.1.1.1) and Google (8.8.8.8) DNS-over-HTTPS and
   connects to the resulting IP itself. That sidesteps hosts-file entries and DNS filters, which is an evasion pattern.
4. Signs relay-chosen data with your Mojang profile key. It signs a string the relay sends with your chat-signing
   key. Domain-separated, so probably harmless, but unusual. `joinServer` alone is sufficient.
5. Relay can swap friends' keys. Public keys come from the relay. I found no key pinning, key-change warning or
   safety-number comparison, so a malicious or compromised relay could read "end-to-end" chats.
6. Secrets stored in plain text: `strenthphone_identity.json` (private keys) and `strenthphone_messages.json`.
7. Everything depends on one operator's servers; they see all metadata.

## What the replacement does differently
| Concern | Handset |
|---|---|
| Auto connect | Never connects until the player enables it and enters a relay address |
| Hidden hosts / DoH | One address, chosen by the player, normal system DNS and TLS, `wss://` only (ws:// only for localhost) |
| Profile-key signing | Not used. Only `joinServer` with a per-connection challenge; token stays on the machine |
| Key swapping | Keys pinned on first sight; a change blocks sending and holds messages until accepted; 60-digit safety numbers |
| Plain-text keys | Optional passphrase (PBKDF2 + AES-GCM); owner-only file otherwise |
| Operator trust | Self-hostable relay, about 400 lines, documented |
| Forward secrecy | Fresh ephemeral key per message and per call |
| Replay | Per-call sequence window; message nonce de-duplication |
