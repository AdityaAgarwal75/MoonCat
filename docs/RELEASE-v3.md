# MoonCat 3.0.0-alpha.7

- Source search budget now controls discovery and playback-readiness checks on Play and next-episode autoplay. A source can start early as soon as it is ready.
- Default search budget is 10 seconds. The settings offer finite 1–30 second budgets; legacy Instant and Unlimited choices display as 1 and 30 seconds.
- Failed HTTP probes no longer fall back to blindly starting the first URL after a deadline. Torrent metadata fallback uses readiness ranking rather than provider arrival order.
- Both provider reservation and zero-frame startup recovery from Alpha 6.1 remain active.
- Save the outgoing episode's progress before detaching its renderer and torrent during episode handoff.
- Keep a catalog preview in the Home hero while catalog focus is being restored.
- Wrap long settings category names and explain source readiness and seeder ranking in Stream Selection.

This is an Android TV / Fire TV build. Network throughput and cold torrent availability still depend on providers and peers. Automated checks and emulator results do not replace physical-device playback verification.
