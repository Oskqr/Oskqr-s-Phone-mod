# Handset relay

Needs Node 20+. Players connect to it from the mod; you host it.

    npm install
    PORT=8787 npm start

By default it listens on 127.0.0.1 only. Put a TLS reverse proxy in front (the mod refuses plain ws:// except localhost).
Caddy example (certificates are automatic):

    relay.example.com {
        reverse_proxy 127.0.0.1:8787
    }

Players then enter `wss://relay.example.com/v1/ws` in the phone's settings.

Settings (environment variables): PORT, HOST, DATA_FILE (default ./data.json), AUTH_MODE (`mojang` default, `dev` = no
account checks, tests only), SESSION_SERVER (override for testing).

## What the relay can and cannot see
- Sees: Minecraft UUIDs and names, who is friends with whom, who messages/calls whom and when, who is in which group call, message and frame sizes, IP addresses of connected players.
- Cannot see: message text or call audio/video (end-to-end encrypted between the two players).
- Never receives: Minecraft access tokens. Login works through Mojang's session server (client `joinServer`, relay `hasJoined`).
- Stores: public keys, friend relationships, and undelivered encrypted messages (deleted when acknowledged, or after 30 days).

Run `AUTH_MODE=dev` only on your own machine.

## Tests
    npm install
    node test-rooms.js     # group-call rules: friends-only, slot spoofing, key forwarding, leaving
Group calls: up to 6 people. The relay only lets a room form between people who are all friends with each other,
checks every media frame carries the sender's own slot, and fans frames out without being able to read them.
