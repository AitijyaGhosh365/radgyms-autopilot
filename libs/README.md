# Required local mod jars

This project compiles against your installed Minecraft mods as `modCompileOnly`
dependencies. Drop these jars into this folder (they are git-ignored):

- `Cobblemon-fabric-1.8.4+1.21.1.jar`
- `rad-gyms-fabric-0.5.1.jar`
- `rctapi-fabric-1.21.1-0.16.2-beta.jar`
- `fabric-language-kotlin-1.14.4+kotlin.2.5.0.jar`
- `cobblemon_smartphone-fabric-2.6.0.jar`

Exact filenames are referenced by `build.gradle`. Get them from Modrinth/CurseForge
or from your own mods folder.
