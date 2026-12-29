# FEAS

Lowers the CPU frequency ceilings of the game in the foreground as long as its frames stay on time.

| Part | Where |
|---|---|
| Control loop, `/dev/feas`, `/sys/kernel/feas` | kernel, `drivers/misc/feas` |
| When to run and how much headroom to leave | `power/`, loaded into the Power HAL |
| Which app is a game, and its game mode | `server/`, loaded into system_server |
| SELinux, init, VINTF, properties | here |
| Tuning for the SoC | `feas.json` in the device tree |

The platform only has generic hooks for it, which do nothing on other devices:

- `frameworks/native` reports queued buffers if `libgui.feas_headers` is set.
- `hardware/lineage/interfaces` lets the Power HAL load `power_libperfmgr.policy_lib`.

## Adding a device

1. Sync this repository to `hardware/feas`, and use platform repositories that have the hooks above.
2. Enable `CONFIG_FEAS=m` in the kernel and load `feas.ko`.
3. `include hardware/feas/BoardConfig.mk` and inherit `hardware/feas/feas.mk`.
4. Add `/dev/feas 0666 root system` to the device's `ueventd.rc`.
5. Add `org.lineageos.feas.GameSessionService` to `config_deviceSpecificSystemServices` in the
   overlay of the device for `frameworks/base`. A list replaces the one of another overlay, so it has
   to name all services of the device.
6. Install a `feas.json` to `/vendor/etc`.

## feas.json

- `MaxFps`: refresh rate of the display.
- `BudgetPct`: share of a frame the game may be busy, per game mode.
- `Kernel`: written to the nodes of the same name in `/sys/kernel/feas`. The driver keeps its default
  for a node that is missing or that it refuses, and the Power HAL logs a refused one. Two of them
  depend on the SoC:
  - `big_min_khz`: lowest ceiling for Big. Use the frequency with the lowest power per MHz. Without
    it Big is never limited, and Prime only until it is as fast as Big.
  - `touch_prime_min_khz`: lowest ceiling for Prime right after a touch, about 85 % of its maximum.
    Without it a touch lifts all limits.
