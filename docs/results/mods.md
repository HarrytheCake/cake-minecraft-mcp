# Results: mods for one start

2026-12-30, Windows 11. Each row is one real start with `allow_mods = true`, up to the title screen, and a normal stop. "Ready after" includes Gradle and the downloads.

| Project | `mods` | What came of it | Ready after |
|---|---|---|---|
| `testbeds/fabric-1.20.4` | `jei`, `modmenu` | Both, plus Fabric API and Text Placeholder API. Fabric Loader translated the released jars | 166 s, the first start of this folder |
| The same, `without_gradle` | `modmenu` | The same libraries | 48 s |
| `testbeds/neoforge-1.21.1` | `jei` | JEI and its library MezzConfig | 47 s |
| The same | `jei`, `-mezzconfig` | `MODS_REFUSED`: "Mod jei requires mezz_config 0.6.10 or above, and below 1.0.0" | Ended after 25 s |
| A copy of it with `neo_version=21.1.230` | `jei` | JEI needs 21.1.238, so this start used it. `gradle.properties` still said 21.1.230 | 139 s, with a new NeoForge to prepare |
| A mod project on Fabric 26.1.2 with 31 mods in its folder | `modmenu`, `jei` | Fabric Loader 0.20.1 instead of the project's 0.18.6, because of Sodium Extra. JEI, MezzConfig and Fabric API were there already and stayed | 70 s |

After each stop the `mods` folder had exactly the files from before.

**What the tries showed**

- Replacing NeoForge as a dependency looks as if it worked, but its plugin still prepares the project's version. Hence the way over the property.
- A file named by its whole SHA-512 can make a path too long for Windows. 32 characters of it are enough for a name; the content is still checked against all of it.
