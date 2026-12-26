# MCEF for WebDisplay-KRKR

This directory contains the MCEF library distributed with WebDisplay-KRKR.
CinemaMod's MCEF and the changes to that library are licensed under
LGPL-2.1-or-later. The full license is in LICENSE. JCEF and its native
bridges have separate BSD-style notices in licenses/.

## Changes through 2026-12-26

- Based on [CinemaMod MCEF](https://github.com/CinemaMod/mcef/tree/4cecd7b1f009280694a42c255398a3e3d2ca417c).
  The NeoForge distribution builds a Java library without a separate mod
  entry point. The outer mod registers the client-only mixins and languages.
- Updated Java bindings and Windows x64 bridges from [CCBlueX/java-cef](https://github.com/CCBlueX/java-cef/tree/2af1f7618b6923f14ccb0e54e93c63edd49635cb).
  Retained the local launcher argument, input, browser lifetime, audio,
  rendering and shutdown adaptations. Selected the CEF 158 compatibility
  build on Windows x64. Full CEF runtime archives are downloaded separately.
  Added a live-client query in CefApp.java on 2026-12-26 so shutdown can
  drain close callbacks before disposing of the native application.
- Updated first-run installation, UI, pinned manifests, repair archive,
  mirror selection, recovery, profile locking and retirement of old caches.
  The test sources and Windows pinning script are included.
- Local changes to MCEF Java sources are identified in file headers.
  The runtime manifest, mixin configuration, translations, build and test
  scripts are maintained with this fork.

## Rebuild or replace

Get the complete source archive matching the release. Follow BUILDING.md
at its root. Edit the library under mcef/src, or substitute a compatible
implementation in that subproject. Run the normal root build to rebuild
the nested JAR and its metadata. No signing key is required. Modification
for personal use and reverse engineering for debugging such modifications
are permitted. Please preserve the library's license and notices.
