# Protocol

UDP, port 47800 on the phone. Integers are little-endian. The Vita's side is `vita/core/ps_proto.c`, the phone's
`host/core/phoneshine/core/HostServer.java`.

## Before a session (plain)

Every packet starts with `PSH1` and a letter, then the Vita's 8-byte id.

| Letter | From | Rest |
|---|---|---|
| `D` | Vita, broadcast | find phones |
| `H` | phone | name length, name |
| `C` | Vita | 16-byte random, fps u8, kbit/s u16, 16-byte tag |
| `A` | phone | the Vita's random, the phone's random, tag |
| `E` | phone | reason: 1 wrong key, 2 not sharing, 3 busy. Not signed, so it is only shown if connecting fails |

The key is PBKDF2-HMAC-SHA256 of the pairing code (12 of 30 symbols, about 59 bits), 20000 rounds. Tags are HMAC-SHA256 of all
bytes before them, cut to 16. Each direction gets its own session key: HMAC(key, `psh1 c2h` or `psh1 h2c`, both randoms).
A new session replaces the old only when a packet sealed with its key arrives, so replaying an old `C` does nothing.

There is no forward secrecy: someone who records a session and later learns the pairing code can read the recording.

## In a session (sealed)

`S`, counter u64, ChaCha20-Poly1305 ciphertext and tag. The nonce is four zero bytes and the counter; the first 9 bytes are signed too.
The phone refuses repeated counters. First plaintext byte is the type:

| Type | From | Body |
|---|---|---|
| 1 video | phone | frame u32, part u16, parts u16, flags u8 (1 = key frame), up to 1300 bytes of H.264 Annex B |
| 2 sound | phone | sequence u32, 10 ms of 48 kHz stereo IMA ADPCM |
| 3 pong | phone | time from the ping |
| 4 status | phone | input mode u8 (0 none, 1 touch, 2 gamepad), sound u8 |
| 5 bye | phone | |
| 16 input | Vita | sequence u32, buttons u32, four stick bytes, touch count, then id u8, x u16, y u16 each. Always the full state |
| 17 resend | Vita | frame u32, count u8, part u16 each. Count 0 means the whole frame |
| 18 key frame | Vita | |
| 19 ping | Vita | time u32, frames lost since the last ping u16; the phone lowers its bitrate when frames are lost |
| 20 command | Vita | 1 back, 2 home, 3 recents, 4 switch input; then an id u32, sent three times and run once |
| 21 bye | Vita | |

Video is always 960x544. A missing part is asked for again after 3 ms and then every 15 ms; after 120 ms the Vita gives up on the frame and
asks for a key frame. Either side ends the session after 5 seconds of silence.
