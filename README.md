# Omnibeam

Omnibeam turns an Android phone into a remote for TVs, air conditioners, and other appliances. Use Wi-Fi for a compatible smart TV or MQTT device, or aim an infrared emitter at an appliance that uses a handheld IR remote. Save each remote to a room so you can find it again.

**Have the app installed?** Open **My remotes → Add remote**. For instructions for your device, see the [user guide](docs/HELP.md).

## Compatibility

Omnibeam runs on Android 8.0 (API 26) or newer. Choose the connection that matches your device.

| Device | Connection | What you can control |
| --- | --- | --- |
| Roku players and TVs | Roku ECP over local HTTP | Navigation, playback, options, replay |
| Samsung Tizen TVs with the port 8001 remote endpoint | Local WebSocket | Navigation, volume, channels, source, power |
| LG webOS TVs with the port 3000 endpoint | SSAP and input WebSockets | Navigation, volume, power off |
| Android TV and Google TV with Android TV Remote Service v2 | Paired TLS connection | Navigation, playback, volume, power |
| Lights, fans, and plugs that accept MQTT commands | MQTT broker over TCP or TLS | On and off |
| IR TVs, cable boxes, fans, projectors, and AV receivers | Built-in IR blaster or supported USB emitter | Buttons in the selected remote profile |
| Mitsubishi Electric ACs using the 144-bit protocol | Infrared | Power, mode, 16–31°C setpoint, fan, vertical swing |

The bundled IR catalogue contains **827 profiles and 17,585 commands**. Check the model of your appliance or its original remote. Models from the same brand can use different signals. A phone can use all Wi-Fi features without an IR blaster.

## Build and install

1. Open the checkout containing the app in Android Studio. Select **JDK 17** for Gradle. In SDK Manager, install **Android SDK Platform 35**, **Build Tools 34.0.0**, and **Android SDK Platform-Tools**.
2. Build the debug APK from the repository root. Use the included Gradle wrapper.

   ```sh
   ./gradlew assembleDebug
   ```

3. Copy `app/build/outputs/apk/debug/app-debug.apk` to your Android phone and open it to install. For a phone connected over USB with debugging enabled and authorized, you can install it directly.

   ```sh
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

On Windows, use `gradlew.bat` in place of `./gradlew`. To try your first command after installation, follow the [TV setup instructions](docs/HELP.md#connect-a-smart-tv) or [IR setup instructions](docs/HELP.md#connect-an-infrared-appliance).

## Development

| Where to look | What it contains |
| --- | --- |
| [Android app](app/src/main/java/dev/omnibeam/) | Kotlin and Jetpack Compose screens, Room storage, mDNS and SSDP discovery, network adapters, IR encoding and USB transmission |
| [Control layouts](app/src/main/assets/layouts.json) | Button labels and commands for network and AC remotes. Other IR remotes get their buttons from their selected profile. |
| [Android TV messages](app/src/main/proto/) | Pairing and remote-control protobuf definitions |
| [Automated tests](app/src/test/java/dev/omnibeam/RemoteTest.kt) | Activity startup, Room persistence, IR catalogue encoding, climate packets, and simulated Roku, Samsung, LG, and MQTT connections |

Run the local tests and Android lint from the repository root.

```sh
./gradlew testDebugUnitTest lintDebug
```

The automated tests check command encoding and protocol exchanges. Confirm pairing, USB interoperability, IR reception, and discovery on a home LAN with physical devices.

## IR catalogue and credits

A prebuilt SQLite catalogue ships with the app. For a catalogue update, check out the pinned Flipper-IRDB revision and run the importer from the Omnibeam root. It reads supported parsed protocols and raw recordings and prints the profile and command counts. [Source revision](https://github.com/Lucaslhm/Flipper-IRDB/tree/677dcea60a8bcfb4071062bbb6bf518768505628) · [Importer](scripts/catalog.py)

```sh
python3 scripts/catalog.py /path/to/Flipper-IRDB app/src/main/assets/catalog.db
```

The IR data comes from Flipper-IRDB under CC0. The Android TV protobufs come from androidtvremote2. The Mitsubishi encoder follows the 144-bit frame layout documented by IRremoteESP8266. [License notices](notices/) · [Android TV definitions](https://github.com/tronikos/androidtvremote2/tree/387de891bd7d0cacf44ede7841470db153c53009/src/androidtvremote2) · [Mitsubishi protocol reference](https://github.com/crankyoldgit/IRremoteESP8266/blob/master/src/ir_Mitsubishi.h)
