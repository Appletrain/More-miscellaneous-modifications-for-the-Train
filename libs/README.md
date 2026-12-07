# Local Dependencies (`libs/`)

This directory does **not** track binary JARs in Git.

- `org.agmas:star_rail_express` and `com.habitrain.core:habitrain_core` are resolved via Maven (`mavenLocal()` or Appletrain GitHub Packages).
- `automodpack-mc1.21.1-fabric-4.0.6.jar` is resolved automatically from `../../shared-libs/` (or `-PappletrainSharedLibs=<dir>` / `APPLETRAIN_SHARED_LIBS`, falling back to `libs/`).
