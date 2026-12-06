# MoonCat Fire TV alpha.14

Comet and MediaFusion (Midnight instances) join the default source list. Existing profiles receive the new providers once. Custom providers and current enabled states are retained.

Direct-stream checks and torrent readiness checks now follow incoming provider results independently. A working direct stream can start while an earlier torrent is still connecting. The shortlist reserves space across four providers while keeping the existing cap on simultaneous torrent preloads. Playback still prefers ready 1080p sources.

This signed Fire TV APK updates alpha.13 in place. Source availability varies by title and network.
