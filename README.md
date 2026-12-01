# NovaShell

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" alt="NovaShell icon" width="96" align="right" />

NovaShell is an Android terminal and Linux environment built on [Termux](https://github.com/termux/termux-app), with:

- **Built-in Bluetooth, Bluetooth Low Energy (BLE), Wi-Fi and network control** from the terminal with the `nova` command. No plugin app needed.
- **A Device tools screen** to do the same with touch: scan BLE devices and Wi-Fi networks, toggle radios, connect to networks.
- **Faster terminal output**: up to 5× faster for CJK, emoji and accented text and about 2× faster for plain and colored output (see [Performance](#performance)).
- **Easier to use**: built-in color themes, saved command snippets, and quick access to everything from the drawer.

It is fully compatible with the Termux package repositories: more than 1000 packages installable with `pkg`.

## Contents

- [Features](#features)
- [The `nova` command](#the-nova-command)
- [Permissions](#permissions)
- [Installation and compatibility](#installation-and-compatibility)
- [Building](#building)
- [Performance](#performance)
- [Rebranding](#rebranding)
- [Project layout](#project-layout)
- [Credits and license](#credits-and-license)

## Features

### Device control built in

`nova` talks to the app over a private Unix socket that only the app's own shell (and root) can connect to. Commands stream their results live, exit with meaningful codes, and print JSON with `--json` for scripting.

```console
$ nova ble scan -d 5 --min-rssi -80
Scanning for 5.0s, press Ctrl-C to stop...
F4:12:FA:3C:91:0B   -48 dBm  Mi Smart Band 6  services: fee0  mfr: Xiaomi
C8:2B:96:A1:07:5E   -63 dBm  (unnamed)  [iBeacon major=1 minor=42]  mfr: Apple
Found 2 devices.

$ nova ble read F4:12:FA:3C:91:0B 2a19      # battery level
5a  "Z"  (90)

$ nova ble notify F4:12:FA:3C:91:0B 2a37    # heart rate, until Ctrl-C
12:31:05.114  0648  (18438)
12:31:06.121  0649  (18694)

$ nova wifi scan --unique
BSSID              RSSI  CH  BAND     SECURITY   SSID
a4:91:b1:22:3f:10  -41   36  5 GHz    WPA2/WPA3  home
a4:91:b1:22:3f:11  -52   6   2.4 GHz  WPA2       home-iot

$ nova net info --json | jq -r '.networks[0].addresses[]'
192.168.1.23/24
```

### Device tools screen

Open the drawer and tap the antenna icon, or long-press the terminal and choose **Device tools**. It has three tabs:

- **Bluetooth**: adapter state, toggle, live BLE scan sorted by signal strength, with decoded beacons, services and manufacturer for every device.
- **Wi-Fi**: connection details, toggle, network scan, and connecting with a password.
- **Network**: active networks, addresses, gateways, DNS, private DNS and interfaces.

### Easier to use

- **Color themes**: tap the palette icon in the drawer (or long-press the terminal and choose **Color theme**) to switch between Nova, Dracula, Tokyo Night, Catppuccin Mocha, Gruvbox, Nord, One Dark, Monokai and Solarized. Themes are applied instantly by writing `~/.termux/colors.properties`. A hand-made colors file is backed up to `colors.properties.bak` first, and **Default** restores the stock colors.
- **Command snippets**: tap the `</>` icon in the drawer to insert a saved command at the prompt. Long-press a snippet to run it immediately or delete it. Snippets live in `~/.termux/snippets` (one `Label: command` per line), so you can edit them with any editor too.
- **New look**: indigo theme, new launcher icon (adaptive, round and themed/monochrome variants) and TV banner.

## The `nova` command

```text
nova <command> [args] [--json] [--help]
```

| Command | What it does |
| --- | --- |
| `nova bt status` | Adapter state, name and supported BLE features (2M/Coded PHY, extended advertising) |
| `nova bt on` / `off` | Turn Bluetooth on or off (falls back to the system prompt or settings when Android requires it) |
| `nova bt paired` | List paired devices with type and class |
| `nova bt scan [-d SECONDS]` | Discover classic Bluetooth devices |
| `nova bt pair ADDRESS` / `unpair ADDRESS` | Pair or remove a pairing |
| `nova ble scan [options]` | Scan BLE devices. Filters: `--name`, `--address`, `--service UUID`, `--min-rssi DBM`, `--limit N`, `--all`, `--balanced`, `-d SECONDS` (0 = until Ctrl-C) |
| `nova ble connect ADDRESS` | Connect and keep the connection open across commands |
| `nova ble services ADDRESS` | List services and characteristics with their properties |
| `nova ble read ADDRESS UUID` | Read a characteristic, shown as hex, text and integer |
| `nova ble write ADDRESS UUID HEX` | Write hex, or `--text TEXT` / `--base64 DATA`, optionally `--no-response` |
| `nova ble notify ADDRESS UUID` | Stream notifications or indications (`-d SECONDS`, `--count N`) |
| `nova ble mtu ADDRESS SIZE` / `rssi ADDRESS` / `priority ADDRESS high` | Connection tuning and signal strength |
| `nova ble list` / `disconnect ADDRESS` / `disconnect --all` | Manage open connections |
| `nova wifi info` | Connection details: SSID, signal, band, channel, Wi-Fi standard, link speeds, IP, gateway, DNS |
| `nova wifi scan [--unique]` | Nearby networks with security type, strongest first |
| `nova wifi on` / `off` | Turn Wi-Fi on or off |
| `nova wifi connect SSID [PASSWORD] [--hidden]` / `disconnect` | Join or leave a network |
| `nova net info` / `interfaces` | Networks, addresses, routes, DNS, proxy and interfaces |
| `nova perm status` / `request` / `settings` | Inspect and grant the permissions device commands need |

UUIDs can be 16 bit (`2a19`, `0x2A19`), 32 bit or full 128 bit. Well-known services, characteristics, company IDs, iBeacon and Eddystone frames are decoded.

A connection opened implicitly by `read`, `write`, `notify` and the like is closed when the command ends, unless you pass `--keep` or connected beforehand with `nova ble connect`.

**Exit codes**: `0` success, `1` failure, `2` usage error, `3` permission missing, `4` hardware missing or turned off, `5` timeout, `69` app not reachable, `130` interrupted.

**JSON output**: `--json` prints a JSON object or array. Streaming commands (`ble scan`, `ble notify`, `bt scan`) print one JSON object per line, ready for `jq`:

```sh
# Log the battery level of a device every minute
while true; do nova ble read "$ADDR" 2a19 --json | jq -c '{time: now, battery: .uint_le}'; sleep 60; done

# Names of BLE devices in range
nova ble scan -d 3 --json | jq -r '.name // empty' | sort -u
```

## Permissions

Runtime permissions are requested the first time a command needs them: a prompt appears in the app and the command continues once you answer. `nova perm request` asks for everything up front.

| Feature | Permission | Why |
| --- | --- | --- |
| BLE and Bluetooth scans, Wi-Fi scans, Wi-Fi network name | Location | Android requires location permission to scan for nearby devices and networks. Location services must also be turned on. |
| Bluetooth state, pairing, GATT | Bluetooth (granted at install) | Required to use Bluetooth at all. |
| Wi-Fi on/off and connect | Change Wi-Fi state (granted at install) | Required to manage Wi-Fi. |

Nothing is accessed in the background, and no data leaves the device.

## Installation and compatibility

NovaShell keeps the Termux package name `com.termux`, because the bootstrap and every package in the Termux repositories are compiled for the `/data/data/com.termux/files/usr` prefix. As a result:

- NovaShell **replaces** Termux. It can't be installed side by side with it.
- Android only installs an update signed with the same key as the installed app. To switch from a Termux build from F-Droid, GitHub or Google Play, back up your home directory (`termux-backup`), uninstall Termux, install NovaShell, then restore.
- Termux plugin apps (Termux:API, Termux:Boot and others) share a user ID with the app and must be signed with the **same key** as NovaShell. Plugins from F-Droid won't work with a NovaShell build. Build them with your key, or use the built-in `nova` commands instead of Termux:API for Bluetooth and Wi-Fi.
- Android 7 and newer are supported, like Termux. On Android 12 and newer, Android may kill background processes; see [this Termux issue](https://github.com/termux/termux-app/issues/2366) for how to disable the phantom process killer.

## Building

Requirements: JDK 17 or newer, the Android SDK (platform 36) and NDK `29.0.14206865`. Android Gradle Plugin installs the NDK automatically when licenses are accepted.

```sh
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew assembleDebug          # APKs in app/build/outputs/apk/debug/novashell_*.apk
./gradlew testDebugUnitTest      # Unit tests of all modules
```

The bootstrap zips are downloaded from the Termux package releases and verified by checksum during the build. The `nova` client (`app/src/main/cli/nova.c`) is built by the `buildNovaCli` task with `ndk-build`. It is packaged as `libnova.so` so that Android extracts it as an executable, and the app links it into `$PREFIX/bin/nova` on every start.

## Performance

Terminal throughput measured with `TerminalThroughputBenchmarkTest` (4 MiB of output fed to a 120×40 terminal in 4 KiB chunks, best of 5 runs on a JVM):

| Workload | Before | After | Speedup |
| --- | ---: | ---: | ---: |
| CJK, emoji and accented text | 1.3 MiB/s | 7.1 MiB/s | 5.4× |
| Plain text (`cat`) | 26.7 MiB/s | 54.9 MiB/s | 2.1× |
| Colored output (`ls --color`, compilers) | 31.5 MiB/s | 58.8 MiB/s | 1.9× |
| Full screen redraws (`htop`, `vim`) | 24.3 MiB/s | 42.2 MiB/s | 1.7× |

Results vary between runs. These are the more conservative of two runs; the other measured 7.9, 58.9, 79.8 and 56.3 MiB/s. On-device numbers differ from JVM numbers, but the work removed is the same.

What changed:

- **Character widths** are looked up in a 64 KiB table instead of two binary searches per character. Rows with wide or combining characters scan their cells on every write, so this was the main cost for non-ASCII text.
- **Bitmap garbage collection** checks run once per output chunk instead of as a synchronized call for every character.
- **Glyph width cache**: the renderer measured every non-ASCII character on screen with a native call on every frame; widths are now cached per font.
- **Fewer main thread wake ups** while a program produces a lot of output.

Run the benchmark yourself with:

```sh
TERMINAL_BENCHMARK=1 ./gradlew :terminal-emulator:testDebugUnitTest --tests '*ThroughputBenchmark*' -i | grep BENCHMARK
```

## Rebranding

To rename the app, run:

```sh
scripts/rebrand.sh "My Terminal"
```

This updates the name in `TermuxConstants`, the string resources, the manifest placeholders and the TV banner source. The launcher icon is in `app/src/main/res/drawable/ic_foreground.xml` (adaptive) and `art/*.svg` (legacy PNGs and banner). The brand colors are in `termux-shared/src/main/res/values/colors.xml`.

Changing the **package name** additionally requires recompiling the bootstrap and packages for the new prefix. See the [`TermuxConstants`](termux-shared/src/main/java/com/termux/shared/termux/TermuxConstants.java) javadocs and [building bootstrap archives](https://github.com/termux/termux-packages/wiki/For-maintainers#build-bootstrap-archives).

## Project layout

| Path | Contents |
| --- | --- |
| `app/` | The app: activities, services, settings |
| `app/src/main/java/com/termux/app/device/` | Device API server, command router, Bluetooth/BLE/Wi-Fi/network commands, Device tools screen |
| `app/src/main/cli/` | The `nova` native command line client |
| `terminal-emulator/` | VT100/xterm emulation |
| `terminal-view/` | Terminal rendering and input |
| `termux-shared/` | Shared library: constants, settings, shell environment, Unix socket server |
| `scripts/rebrand.sh` | Rename the app |

## Credits and license

NovaShell is a fork of the [Termux app](https://github.com/termux/termux-app) by the Termux developers and community, and uses the [Termux packages](https://github.com/termux/termux-packages). Please support the [Termux project](https://termux.dev) and its [sponsors](https://github.com/termux/termux-app#sponsors-and-funders). Report NovaShell specific issues in this repository, not to Termux.

Released under [GPLv3 only](LICENSE.md), with the exceptions listed there: the `terminal-emulator` and `terminal-view` libraries are Apache 2.0.
