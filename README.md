# Omnibeam

Omnibeam turns an Android 8.0 or newer phone into a local Wi-Fi and infrared remote. Choose a protocol or an exact IR profile, give the remote a name, and save it to a room. Controls are built from JSON layouts and the buttons available in the selected IR profile.

## Connect a device

Open **Add remote → Discover devices** while the phone and device share a LAN. Select a result or enter the device address manually. Keep the TV on for first-time setup. Guest Wi-Fi and access-point isolation can block discovery and control.

| Device | Setup and controls |
| --- | --- |
| Roku | Enable **Settings → System → Advanced system settings → Control by mobile apps**. ECP sends navigation, playback, and replay commands over HTTP on port 8060. |
| Samsung Tizen | Approve Omnibeam on the TV. The local Samsung remote WebSocket on port 8001 handles navigation, volume, input, and channel commands. Compatibility requires the TV to expose this endpoint. |
| LG webOS | Accept the registration prompt. SSAP on port 3000 handles audio and power-off. A second WebSocket handles navigation. The app saves the TV-issued client key. |
| Android TV / Google TV | Enable Android TV Remote Service, choose **Pair TV**, and enter the six-character code. Remote v2 uses protobuf over TLS on ports 6467 and 6466, an Android Keystore client identity, and a public-key pin established during pairing. |
| MQTT lights, fans, and plugs | Enter a broker URI, such as `ssl://broker.example:8883`, and a command topic. Omnibeam publishes the literal payloads `ON` and `OFF` at QoS 1. Enter the optional broker username when saving and the password on the remote screen. The password lasts for that screen session. TLS uses the phone’s trusted certificates. |
| TVs, cable boxes, fans, projectors, and receivers with IR | Select **Infrared**, search the brand or model, and choose a matching profile. Point the emitter at the appliance. The catalogue contains 17,585 commands across 827 profiles. |
| Mitsubishi Electric AC | Select **AC** for models using the Mitsubishi 144-bit protocol. Each press encodes power, mode, 16–31°C setpoint, fan, and vertical swing, calculates the checksum, and repeats the complete frame. The display tracks the last locally sent setting. Another remote can change the appliance independently. |

Use the phone’s built-in IR emitter or connect a supported external emitter over USB OTG. USB support targets Irdroid and USB IR Toy sampling-mode adapters with firmware v20+, and Flipper Zero in USB CDC CLI mode. Grant Android USB access when prompted. Other USB-C IR protocols need their own driver. AC support depends on the packet family used by the exact appliance. Wi-Fi wake-up depends on the TV keeping its network interface active in standby.

**Edit remote** changes its name or room and can move it to the top of that room. Remotes, climate settings, and the offline IR catalogue use Room databases. Discovery uses Android NSD and SSDP multicast. The app communicates directly with the selected device or broker.

## Build and verify

Use JDK 17 and Android SDK Platform 35 with Build Tools 34.0.0. Open the repository in Android Studio or run:

```sh
./gradlew assembleDebug testDebugUnitTest lintDebug
```

Install the debug APK from `app/build/outputs/apk/debug/app-debug.apk` using Android’s package installer or `adb install -r`. The tests exercise activity startup, Room catalogue lookup, climate encoding and persistence, and local protocol fixtures. Actual IR reception, USB interoperability, discovery on a home LAN, and TV pairing require physical-device testing.

## Catalogue and protocol sources

The prebuilt SQLite asset includes raw signals and parsed NEC, extended NEC, Samsung32, RC5/RC5X, Sony SIRC, and Kaseikyo signals from selected [Flipper-IRDB categories](https://github.com/Lucaslhm/Flipper-IRDB/tree/677dcea60a8bcfb4071062bbb6bf518768505628). To reproduce the asset, check out that revision and run:

```sh
python3 scripts/catalog.py /path/to/Flipper-IRDB app/src/main/assets/catalog.db
```

The importer skips unsupported protocols and untransmittable raw timings. Source data is distributed under CC0. Android TV protobuf definitions come from [androidtvremote2](https://github.com/tronikos/androidtvremote2/tree/387de891bd7d0cacf44ede7841470db153c53009/src/androidtvremote2). License texts are in `notices/`. The Mitsubishi frame layout follows the protocol documented in [IRremoteESP8266](https://github.com/crankyoldgit/IRremoteESP8266/blob/master/src/ir_Mitsubishi.h).
