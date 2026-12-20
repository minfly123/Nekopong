# MotionFlow

**Animate anything. Create anywhere.**

MotionFlow is a portrait-first Android motion-design editor by **Piizx**, built with Kotlin and Jetpack Compose.

## Current editor foundation

- Multi-layer composition with text and shape layers.
- Independent layer keyframes for position, scale, rotation and opacity.
- Keyframe insertion and removal at the playhead.
- Interpolation with Linear, Ease In, Ease Out, Ease In Out, Smooth and Back easing.
- Timeline scrubbing and real-time preview playback.
- Local editable `.motion` project save/open.
- PNG frame export.
- About screen and branded launcher icon.
- GitHub Actions workflow for debug APK builds.

## Planned professional capabilities

The next development milestones are media import (images, video and audio), richer vector shapes and text styling, layer grouping and parenting, masks and blend modes, effect stacks, 3D camera controls, time remapping, motion blur, project packaging, and MP4/GIF/PNG-sequence export.

These are staged features, not claims that every capability is already implemented.

## Build

Requires JDK 17 and Android SDK 35. Run:

```bash
gradle assembleDebug
```

## Project

- Package: `com.piizx.motionflow`
- Minimum Android: 8.0 (API 26)
- Developer: Piizx
