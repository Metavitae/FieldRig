---
title: "Every shot is judged from zoom distance, steadiness, target movement and weapon"
author: Metavitae
date: 2026-11-05
branch: main
cost: { minutes: 30, tokens: 763389 }
id: l-41814e37
scope: repo
status: active
src: agent
touches:
  - app/src/main/java/com/metavitae/fieldrig/CameraActivity.kt
  - app/src/main/java/com/metavitae/fieldrig/SoloActivity.kt
  - app/src/test/java/com/metavitae/fieldrig/ShotJudgeTest.kt
  - app/src/main/java/com/metavitae/fieldrig/ShotJudge.kt
  - app/src/main/java/com/metavitae/fieldrig/Hud.kt
  - app/src/main/java/com/metavitae/fieldrig/Help.kt
  - app/src/main/AndroidManifest.xml
  - app/src/main/java/com/metavitae/fieldrig/Geometry.kt
  - app/src/main/java/com/metavitae/fieldrig/LinkActivity.kt
  - app/src/main/java/com/metavitae/fieldrig/LinkHub.kt
---

## Decided
- The shot judge is how every shot is measured (founder, Nov 5): distance from the body size in the zoomed picture, shooter steadiness (gyro), target movement (camera speed across the picture with own swing removed, else the target phone still/walking/running), and the weapon (range, flight time, spread) give HIT+zone or MISS+why. It is never a separate test section.

## Watch out
- Projectile speeds are first guesses, not in the weapon sheet yet; tune from field logs (shots.csv columns verdict, lead_m, cam_signed_mps).
- The sign of the own-swing correction (yaw_px) is unconfirmed; check raw_px vs yaw_px in field data.

In the code: ShotJudge.kt (judge), CameraActivity.finishBurst (verdict after the target phone answers), SoloActivity movement runs (one weapon each).
