# Field Rig

Throwaway Android test tool (code name only, not a product). Three experiments:

1. **Body finder** - MediaPipe pose on the back camera: head / torso / arms / legs found, distance from body height in the picture (helper height setting, default 1.70 m), compass heading, tilt, zoom up to the phone's maximum.
2. **Marker reader** - largest patch of a chosen bright colour (orange, green, pink, blue) and its size in the picture.
3. **Phone-to-phone link** - Google Nearby Connections (P2P_CLUSTER, Bluetooth + Wi-Fi, no internet). Host sends a numbered message every 2 s, receiver counts and answers, relay passes along.

Nothing is photographed or recorded. Logs are small CSV files (Save to Downloads / Send from the start screen).

Built by GitHub Actions; each build is published as a release (newest 3 kept). Pose models are downloaded at build time from Google's MediaPipe model storage (Apache 2.0).
