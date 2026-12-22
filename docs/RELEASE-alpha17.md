# MoonCat Alpha 17

- Fire TV: Play checks enabled providers in parallel. It briefly compares viable sources, prefers Full HD and retries alternatives on startup or playback errors. If Full HD is unavailable, suitable lower resolutions can play. The Sources button is always available during the search.
- Fire TV: Home preloads shelves in display order, reuses recent catalogue results, and records the time to the first populated row for profiling.
- Fire TV: Open the player's More controls and select Find in captions to search loaded timed subtitle tracks and jump to a matching line.
- Mobile 1.0.4 beta: play a local video or direct HTTPS media link, load a matching SRT/WebVTT file, and search for a word or phrase to jump to its timestamp. Captions are processed on the phone. This is not speech-to-text. An authorized HTTPS add-on can also play supported bundled catalogue titles on your phone, preferring advertised Full HD and trying another direct source on error. Add the manifest separately on each device; account-only streams, provider settings and progress are not transferred.

- Phone-to-TV: updated devices pair over private Wi-Fi using a TV-generated QR code and a pinned TLS connection. Open the QR on your phone (or paste its contents), then confirm. Choose a bundled catalogue title and send it to the TV, which resolves and plays it independently. Continue on linked TV sends the current phone playback position too. This is title handoff, not phone-screen mirroring. The phone's pairing lasts for its app session; revoke the pairing on the TV if needed. Old cleartext companion builds do not connect to this version.

The workflow uses isolated package names when trusted signing is missing and never publishes those artifacts as upgrades. Source availability and hardware behavior depend on the device and provider. A short HTTP sample is a startup-readiness hint, not a sustained throughput or decoder guarantee.
