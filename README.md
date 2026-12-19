# Rad Gyms Autopilot

Client-side Fabric mod for Minecraft 1.21.1 that automatically completes
[Cobblemon Rad Gyms](https://modrinth.com/mod/rad-gyms) using a gym key.

It only runs keyed gyms — it never uses wild gym entrances or fights wild trainers.

## Features

- Uses a `rad_gyms:gym_key` from your hotbar and runs the gym automatically.
- Walks to each trainer in order (junior → senior → leader) inside the gym instance.
- Answers Cobblemon battles automatically for **singles, doubles and triples**:
  - type-effectiveness / STAB / power move scoring,
  - target selection in multi battles,
  - forced-switch selection after faints.
- Auto-clicks the Rad Gyms "Ready to fight?" dialogue Proceed button.
- Finds the exit block after the leader, uses it, and returns to the overworld.
- Auto-continues while gym keys remain in your inventory.
- Optional "heal after every battle" via the Cobblemon Smartphone mod, with HP + PP
  verification and 10 s retries.

## Controls

- `F10` — open the menu (on/off, gym level, heal toggle).
- `K` — quick toggle on/off.
- `/rgauto start|stop|status|level <n>|menu`

Settings are saved to `config/radgyms_autopilot.json`.

## Requirements

- Minecraft 1.21.1, Fabric Loader 0.17.2+
- Fabric API
- Cobblemon 1.8.4+
- Rad Gyms 0.5.1+
- (optional) Cobblemon Smartphone for the heal option

## Building

1. Place the required mod jars into `libs/` (see `libs/README.md`).
2. Run `./gradlew build`.
3. The output jar is in `build/libs/`.

The jar is **client-only** (`"environment": "client"` in `fabric.mod.json`); no server
installation is needed. On multiplayer this is automation — respect the server's rules
and anti-cheat.

## License

MIT. See `LICENSE`.
