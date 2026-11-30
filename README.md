# Animated GIF Viewer for PyCharm

[![Build](https://github.com/louis1642/pycharm-gif-viewer-plugin/actions/workflows/build.yml/badge.svg)](https://github.com/louis1642/pycharm-gif-viewer-plugin/actions/workflows/build.yml)
[![Latest release](https://img.shields.io/github/v/release/louis1642/pycharm-gif-viewer-plugin)](https://github.com/louis1642/pycharm-gif-viewer-plugin/releases/latest)
[![License: GPL v3+](https://img.shields.io/badge/license-GPL--3.0--or--later-blue)](LICENSE)

A small IntelliJ Platform plugin that **plays animated GIFs** in PyCharm (and other JetBrains IDEs).

The built-in image viewer in JetBrains IDEs shows only the first frame of a GIF. This plugin replaces it for
`.gif` files with an editor that plays the animation at the file's own timing. You can pause, step frame by
frame, change speed and zoom. The viewer reloads by itself when the file is rewritten on disk.

It was written for checking simulation output (e.g. matplotlib/imageio animations) without leaving the IDE.

## Features

- **Faithful playback**: per-frame delays and looping. Delays of 0–10 ms are shown as 100 ms, as browsers do.
- **Controls**: play/pause, first/previous/next frame, playback speed 0.25×–4×.
- **Zoom**: fit-to-window (default: shrinks large GIFs, never enlarges small ones), actual size,
  zoom in/out, and Cmd/Ctrl + mouse wheel zooming around the pointer. Pixels stay sharp when enlarged.
- **Status line**: frame `n / N`, frame delay, image size, total duration, file size and zoom level.
- **Live reload**: when the GIF changes on disk (e.g. a re-run overwrites it), the editor reloads and keeps
  the current frame position.
- **Light on resources**: decoding runs off the UI thread. Playback pauses while the tab is hidden, and
  memory is capped at about 64 MB per open GIF however many frames it has (see [Design](#design)).
- **Correct rendering**: frame offsets, transparency and all four GIF disposal methods. Every frame is checked
  pixel by pixel against Pillow.
- **Graceful fallback**: if the JDK decoder rejects a malformed GIF, the file is still animated using AWT's
  built-in GIF renderer, without the controls.
- **Updates from GitHub**: installed copies pick up new releases through the IDE's normal plugin update
  check (see [Updates](#updates)).

### Keyboard shortcuts

Click the image first so the viewer has keyboard focus.

| Key | Action |
| --- | --- |
| <kbd>Space</kbd> | Play / pause |
| <kbd>←</kbd> / <kbd>→</kbd> | Previous / next frame (pauses; wraps around) |
| <kbd>Home</kbd> | First frame |
| <kbd>Cmd</kbd>/<kbd>Ctrl</kbd> + wheel | Zoom in / out around the pointer |

## Requirements

- A JetBrains IDE on platform build **263 (2026.3) or newer**. Developed and tested with
  PyCharm 2026.3.0.2 (build PY-263.7307.351) on macOS (Apple silicon).
- To build locally: only the IDE itself. The build uses the IDE's bundled JDK and its own platform jars, so
  there is no Gradle, no separate JDK and nothing to download. CI builds with JDK 25 against the PyCharm
  platform jars from JetBrains' Maven repository.
- To run the decoder tests: [uv](https://docs.astral.sh/uv/) (Pillow and NumPy go into a throwaway environment).

## Installation

1. Download `pycharm-gif-viewer-<version>.jar` from the
   [latest release](https://github.com/louis1642/pycharm-gif-viewer-plugin/releases/latest), or
   [build it yourself](#building).
2. In the IDE: **Settings → Plugins → ⚙ → Install Plugin from Disk…** and select the jar.
3. Restart the IDE. Opening any `.gif` now shows the animated viewer.

To remove it, uninstall *Animated GIF Viewer* from the same Plugins page. The built-in image viewer then
handles GIFs again.

## Updates

The plugin is not on JetBrains Marketplace. Updates come from this repository's GitHub releases, which act
as a [custom plugin repository](https://plugins.jetbrains.com/docs/intellij/custom-plugin-repository.html):

```
https://github.com/louis1642/pycharm-gif-viewer-plugin/releases/latest/download/updatePlugins.xml
```

Every release publishes `updatePlugins.xml` next to the jar. The URL above always points to the newest one.

**Automatic setup (1.1.0 and later).** The IDE records where each plugin came from, and a jar installed from
disk has no recorded source. That is what causes the *"Cannot update plugin: Unable to identify where Animated
GIF Viewer was installed from"* notification. On first start, the plugin fixes this by itself:

- it adds the URL above to **Settings → Plugins → ⚙ → Manage Plugin Repositories**. This happens once: if you
  remove the repository later, it is not added back;
- it sets that repository as the plugin's **Updates from** source, but only while no source is recorded.
  A source you chose yourself is never changed.

From then on the IDE's normal plugin update check offers new releases.

**Manual setup** (version 1.0.0, or to redo it): add the URL above under **Manage Plugin Repositories**.
Then open the plugin's page in **Settings → Plugins** (or click *Choose where to get updates from* in the
notification) and set **Updates from** to that repository.

## Building

```bash
./build.sh
```

The script compiles against `/Applications/PyCharm.app` by default, with that IDE's bundled JDK.
`IDE_HOME` selects another IDE: a macOS `.app` bundle, or an unpacked IDE with a top-level `lib/` (as on
Linux, or in CI). `JAVAC` overrides the compiler.

```bash
IDE_HOME="$HOME/ide/pycharm-2026.3" JAVAC="$(command -v javac)" ./build.sh
```

The output is `build/distributions/pycharm-gif-viewer-<version>.jar`. The jar is a plain IntelliJ plugin
(classes plus `META-INF/plugin.xml`) with no third-party dependencies. The version comes from `plugin.xml`.

The plugin declares `since-build="263"` with no upper bound, and uses only long-stable platform APIs. If a
future IDE version rejects or breaks it, rebuild against that version and adjust `since-build` if needed.

## Testing

There are two test suites, and neither touches your IDE settings or installed plugins.

**Decoder tests.** These don't need an IDE window. Run them with:

```bash
test/run_decoder_tests.sh                    # synthetic GIFs only
test/run_decoder_tests.sh path/to/*.gif      # plus your own GIFs
```

The script generates GIFs that cover every disposal method, partial-frame offsets, transparency and
zero-length delays. It decodes each one with the plugin's decoder and checks that:

- every frame matches Pillow pixel for pixel;
- jumping to frames in random order (which uses the snapshot path) gives exactly the same pixels as
  decoding them in order.

**End-to-end test** (macOS). This runs in a real IDE:

```bash
test/run_selftest.sh first.gif second-with-different-frame-count.gif [out-dir]
```

It starts the IDE headless with throwaway config, system and plugin directories and installs the plugin
plus a test-only companion plugin (`test/selftest/`, an `appStarter`). It then checks that:

- the GIF viewer is the only editor offered for `.gif` files, so the built-in viewer is hidden;
- the GIF decodes and playback advances;
- Space pauses and resumes, and ←/→ step frames and wrap around;
- overwriting the file on disk triggers a reload (the frame count changes to the second GIF's);
- the GitHub update repository is added and set as the plugin's update source, and after the IDE exits
  normally both are found in the saved settings (`updates.xml`, `pluginUpdateSources.xml`).

It also writes PNG snapshots of the editor to `out-dir` (default `build/selftest`).

**Update repository check** (macOS). This reads the published `updatePlugins.xml` with the IDE's own
repository client, the same code the update checker uses, including GitHub's redirects. It confirms that the
repository offers the plugin:

```bash
test/check_update_repo.sh 1.1.0     # optionally: <expected-version> <repository-url>
```

> The companion plugin in `test/selftest/` exists only for this test. Do not install it in a real IDE.

What the automated tests cannot cover: the toolbar is filled in only once it appears on screen, so the
headless snapshots show an empty toolbar. Check the toolbar icons by hand after installing.

## Continuous integration and releases

[`.github/workflows/build.yml`](.github/workflows/build.yml) runs on every push to `main` and on every pull
request. It:

1. downloads the PyCharm platform jars once from JetBrains' Maven repository (then caches them);
2. builds the plugin with JDK 25;
3. runs the decoder tests;
4. uploads the jar as a workflow artifact.

To publish a release:

1. Bump `<version>` in [`plugin.xml`](src/main/resources/META-INF/plugin.xml) and add a line to
   `<change-notes>`.
2. Commit, then tag and push:
   ```bash
   git tag v1.2.0
   git push origin main v1.2.0
   ```

For a `v*` tag the workflow also checks that the tag matches the plugin version. It then generates
`updatePlugins.xml` with [`scripts/make_update_xml.py`](scripts/make_update_xml.py) and creates the GitHub
release with both files. Installed copies see the new version at their next plugin update check.

## Design

| File | Role |
| --- | --- |
| [`GifEditorProvider`](src/main/java/dev/local/gifviewer/GifEditorProvider.java) | Claims `*.gif` files. Registered with `order="first"` and the `HIDE_OTHER_EDITORS` policy, so it replaces the built-in image editor for GIFs. |
| [`GifFileEditor`](src/main/java/dev/local/gifviewer/GifFileEditor.java) | The `FileEditor` wrapper. Pauses and resumes playback when the tab is hidden or shown. |
| [`GifViewerPanel`](src/main/java/dev/local/gifviewer/GifViewerPanel.java) | The UI: toolbar, status line, playback timer, zoom, key bindings and reload on VFS content changes. All of its state stays on the UI thread; decoding runs on a pooled thread. |
| [`GifFrameSource`](src/main/java/dev/local/gifviewer/GifFrameSource.java) | Decodes and composites frames. Independent of the IDE, so it can be tested on its own. |
| [`UpdateSourceSetup`](src/main/java/dev/local/gifviewer/UpdateSourceSetup.java) | Registers the GitHub update repository and sets it as the plugin's update source (see [Updates](#updates)). Runs at application start and again when an editor opens, which covers installs without a restart. |

**Compositing.** Frames are drawn onto one ARGB canvas at their offsets. After each frame, its disposal
method is applied: *keep*, *restore to background* (cleared to transparent, as browsers do) or *restore to
previous*. If the very first frame asks to restore to previous, there is nothing to restore, so it is kept,
matching Pillow. Pillow's GIF writer, which matplotlib and imageio use, depends on that when it encodes
later frames as small changes.

**Bounded memory.** Keeping every decoded frame of a 101-frame 1425×427 GIF would take about 250 MB. Instead,
the decoder keeps the live canvas plus a snapshot every *K* frames, with *K* chosen so the snapshots fit in
64 MB. Playing forward decodes one frame per step. Jumping to frame *i* restores the nearest snapshot at or
before *i* and decodes at most *K − 1* more frames. One full decoding pass runs at load time, so every
problem with the file shows up before playback starts.

## License

Copyright (C) 2026 Luigi Catello

This program is free software: you can redistribute it and/or modify it under the terms of the GNU General
Public License as published by the Free Software Foundation, either version 3 of the License, or (at your
option) any later version.

This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the
implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License
for more details.

You should have received a copy of the GNU General Public License along with this program; see
[`LICENSE`](LICENSE). If not, see <https://www.gnu.org/licenses/>.
