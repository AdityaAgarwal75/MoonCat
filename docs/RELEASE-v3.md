# MoonCat 3.0.0-alpha.6.1 for Fire TV

- Next-episode autoplay checks HTTP samples and torrent readiness using the same bounded selection session as initial playback. A matching release group no longer skips verification. Discovery and probes share a 10-second deadline and cancellation ownership.
- Reserve places for both Torrentio and TorrentsDB before truncating probe lists, including inside the native torrent race. Identical hash/file requests are still deduplicated.
- Keep discovery open after an early torrent fails its probe, allowing later provider results to compete before metadata fallback.
- Transfer the next episode's source list into recovery and cancel the old episode's collector. Torrent episode state now updates the current video ID consistently with HTTP playback.
- Recover after 20 seconds without buffer progress even when no first frame was rendered. Paused playback never triggers this recovery. Existing bounded source retries and playhead preservation remain.
- Stop the outgoing renderer and its recovery watchdogs, detach its torrent and finish cleanup before next-episode readiness checks. This prevents errors from the old local route from interrupting the handoff. Retain the winning prepared torrent route for playback.
- In-place update: version code 30006, package dev.mooncat.tv.v2, verified against the existing signing certificate by CI.

Source ranking uses language, availability, release quality, seed counts and file metadata to form a shortlist. HTTP samples and torrent preloads measure readiness; seed/peer labels do not establish sustained download speed. Leechers are not used as a speed score. Known 4K sources and files over 6 GB remain excluded.

Automated regression coverage includes provider starvation at both shortlist layers, delayed discovery, episode selection/cancellation deadlines and stalls before the first frame. Physical Fire TV playback, actual provider responses and sustained bandwidth still require device testing. This remains a prerelease.
