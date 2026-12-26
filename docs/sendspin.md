# Sendspin

[Sendspin](https://www.sendspin-audio.com/) is an open protocol for synchronized audio on a local network. The cast dialog lists two kinds of Sendspin device, and Metrolist takes the opposite role for each:

| In the cast dialog | mDNS service | Metrolist acts as | Session |
| --- | --- | --- | --- |
| Sendspin (a speaker) | `_sendspin._tcp` | the server that plays to the speaker | `SendspinPlayerSession` |
| Sendspin server (Music Assistant) | `_sendspin-server._tcp` | a client with the `source@v1` role, which Music Assistant lists as a live input | `SendspinSourceSession` |

The code follows [spec 1.0.0-rc2](https://github.com/Sendspin/spec) and lives in `cast/sendspin` of `commonMain`. Each platform adds only a decoder.

Metrolist does not advertise a Sendspin server. A speaker that only connects to servers by itself therefore never appears. Use Music Assistant for those speakers.

## Audio

Other cast protocols hand the receiver a URL. Sendspin receives the audio itself, so the session reads the track from the local cast proxy, decodes it to 16-bit stereo and sends chunks of 20 ms.

- Metrolist produces FLAC or PCM at 44.1 or 48 kHz, with 16 or 24 bits. A speaker gets the format it asks for, also while it plays, or else the first one it lists. Formats whose chunks do not fit its buffer are skipped. Audio is sent at most 30 seconds ahead and never beyond the buffer size the speaker reports.
- Servers get 48 kHz FLAC in real time. Pausing sends silence and reports that the input has no signal. After the end of a track that report comes five seconds later.
- Android decodes Opus with the bundled libopus and everything else with `MediaCodec`. Desktop uses FFmpeg. iOS uses `AVAssetReader`, which reads only local files, so the session copies each track to a temporary file first and asks YouTube for AAC.

A volume change goes to the speaker when it supports one. For a server, Metrolist changes the volume of the audio it sends.

## Pairing

Every connection is encrypted with Noise KKpsk2. A device that is not paired yet shows one of these prompts from `SendspinPairing`, which `SendspinPairingHost` renders in every app window:

- A speaker shows or speaks a six-digit code, has a printed eight-digit code, or comes with a token that starts with `SP:`. The user enters it in Metrolist.
- A speaker that allows unpaired access plays without pairing.
- A server pairs with a token or a code. Metrolist shows the token first: paste it in the settings of the device in Music Assistant. If the server asks for a code instead, Metrolist shows that code to enter there. Then play Metrolist from the live inputs.

`SendspinCredentialStore` keeps the device keys, the token and up to 32 pairings of each kind in one secret setting. They are left out of backups, because a restored copy would let two devices use the same identity.

## Checks

`SendspinCryptoTest` compares the cryptography with published vectors, listed in [Test fixtures](test-fixtures.md#sendspin-vectors). `SendspinFlacTest` decodes the FLAC encoder's output with FFmpeg and compares every sample. For anything that changes the protocol, also test against the reference implementation, [aiosendspin](https://github.com/Sendspin/aiosendspin): its `SendspinClient` with `ClientListener` is a speaker, and its `SendspinServer` is the server that Music Assistant uses.
