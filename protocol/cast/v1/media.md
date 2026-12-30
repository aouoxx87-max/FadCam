# FadCast v1 media contract

Pair only on the user-selected nearby link ([pairing](pairing.md)). Trust skips only the local number comparison; it does not accept an invitation, grant projection or allow snapshots. The two JSON files in this directory are synthetic interoperability vectors, not credentials. Decode hex to bytes before constructing the length-prefixed transcripts.

| Mode | Exporter (32 bytes, empty context) | Reserve version / policy | Local ABI |
| --- | --- | --- | --- |
| Numbered synthetic bars | `EXPORTER-FadCast-Probe-v1` | `1 / 0` | `0x46435001` |
| Internal screen | `EXPORTER-FadCast-Screen-v1` | `2 / profile + screenshot bit` | `0x46435302` |

Reserve is **local**, never sent: `[version, role (phone 0, Mac 1), prefix, policy]`, local and authenticated peer IPv4 (4 bytes each), interface index (u32), network handle (u64, zero on Mac), epoch (u64), session ID (16 bytes), phone then Mac SPKI hashes (32 each), exporter (32). Integers are big-endian. In screen mode `auto=1`, `720p30=2`, `1080p30=3`, `720p15=4`, snapshot permission adds `0x80`. Neither role accepts the opposite role in its native reserve entry.

The control channel runs over mutually authenticated TLS 1.3. Both sides must approve the invitation. PORT binds the selected private on-link UDP4 peer and local interface; confine to one connected UDP socket. Only exact host candidates, one video m-line, H.264 PT 102, RTCP mux and complete matching ICE generations are admitted. No DNS, relay, alternate network, TCP media or wildcard listener. Both sides bind exact OFFER/ANSWER bytes, certificate fingerprints, ufrags, identities, role, port, policy, session and epoch in BIND then READY. Probe sends locally generated bars only. Screen media additionally requires Android's visible system-picker grant, `CAPTURE_GRANTED` and the reciprocal ACK in this epoch; no audio, remote input or recording. Fail closed if the route, authorization or session changes. A short resume requires the same live session, fresh mTLS, both directional challenges, a fresh epoch and new media proofs. A remembered identity is not a resume grant.

`FORMAT` is scoped to the accepted screen grant and epoch. Require exactly `revision,width,height,fps,rotation`, strictly advancing revision, even positive sides >=2, rotation 0. Maximum long × short / FPS: `720p15` 1280×720/15, `720p30` 1280×720/30, `1080p30` and `auto` 1920×1080/30. Portrait swaps sides. Rejection must not advance revision, replace the decode lane, change display state or grant snapshot permission. Clear the current frame on pause, revoke or epoch change; a current permitted frame is required to save.
