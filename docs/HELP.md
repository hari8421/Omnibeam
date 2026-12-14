# Omnibeam user guide

Start on **My remotes** and tap **Add remote**. Pick the setup below that matches what you want to control. If you still need the app on your phone, see [Build and install](../README.md#build-and-install).

## Connect a smart TV

1. Turn on the TV. Connect your phone to the same home network. A TV connected by Ethernet can work when the router allows Wi-Fi devices to reach it.
2. Tap **Discover devices** and select your TV. To enter it manually, choose its type under **Device setup** and enter its IPv4 address or hostname. You can usually find the address in the TV’s network settings.
3. Enter a **Remote name** and **Room**, then tap **Save remote**. The remote opens.
4. Follow the matching row below. Try a visible command such as **Home** while watching the TV.

| Type in Omnibeam | First use |
| --- | --- |
| **Roku** | On the Roku, allow local control under **Settings → System → Advanced system settings → Control by mobile apps**. Press **Home** in Omnibeam. |
| **Samsung** | Press **Home**, watch the TV for an access request from Omnibeam, and approve it. The TV must offer the local Samsung remote connection on port 8001. |
| **LG webOS** | Press **Vol +** and accept the registration prompt on the TV. Omnibeam saves the client key for later use. Try an arrow button to check the separate navigation connection. |
| **Google TV** | Use this type for Android TV too. Tap **Pair TV**, enter the six-character code displayed on the TV in **Code on TV**, and tap **Confirm code**. Navigation becomes available after pairing. |

## Connect an infrared appliance

1. Check the phone for a built-in IR blaster. On a phone without one, connect a supported USB emitter with a data-capable USB OTG connection. Supported adapter protocols include Irdroid or USB IR Toy sampling mode with firmware v20+, and Flipper Zero in USB CDC CLI mode.
2. In **Add remote**, choose **Infrared** under **Device setup**. Search for the model printed on the original remote or appliance. Refine a broad brand search to see a more specific match.
3. Select the profile, check the **Remote name** and **Room**, and tap **Save remote**.
4. Aim the emitting end at the appliance’s receiver and try a button with a visible effect, such as volume on a TV. If Android asks for USB access, allow it and press the button again.

The search works offline. Each profile supplies its own buttons. If only some buttons work, try a closer model match by adding another remote. You can remove the old profile after finding the right one.

## Control a Mitsubishi air conditioner

Choose **AC** under **Device setup** if the unit uses the Mitsubishi Electric 144-bit IR protocol. Enter a name and room and tap **Save remote**. Aim the emitter at the indoor unit and press **Power**. Use **Mode**, **Fan**, and **Swing** to cycle the settings. Use **− 1°C** and **+ 1°C** to change the temperature between 16°C and 31°C.

Each press sends the entire configuration shown on screen, including power. **Last remote setting** records what Omnibeam last sent. If someone changes the AC with another remote, check the displayed settings before sending the next command.

## Connect an MQTT light, fan, or plug

Choose **MQTT** under **Device setup**. You need the broker address and the command topic configured for your device. These example values show the expected format.

| Field | Example | What to enter |
| --- | --- | --- |
| **Broker URI** | `ssl://broker.example:8883` | Your broker’s hostname and port. Use `ssl://` for TLS or `tcp://` for plain MQTT. |
| **Command topic** | `living-room/lamp/set` | The exact topic the device listens to, including capitalization. Wildcards are rejected. |
| **Broker username** | `lamp-controller` | Enter a username if your broker requires one. |

Enter a **Remote name** and **Room**, then tap **Save remote**. If you supplied a username, enter the **Broker password** on the remote screen. Enter it again when you reopen the remote. Tap **On** or **Off**. The app publishes the uppercase payload `ON` or `OFF` at QoS 1 with the retain flag cleared.

## Manage saved remotes

Tap **My remotes** to return to the room list. Open a remote and tap **Edit remote** to rename it, change its room, or select **Show first in room**. Tap **Save** to apply the change. To change a TV address, MQTT topic, or IR profile, add a remote with the new settings and test it. Then open the old one, tap **Remove remote**, and confirm **Remove**.

## Troubleshooting

| What you see | What to try |
| --- | --- |
| Discovery finds nothing | Wake the device and check that both devices are on the same LAN. Guest networks often isolate clients. Try the TV’s current IPv4 address under **Device setup**. If manual control works, you can keep using that remote even when multicast discovery is unavailable. |
| A saved Wi-Fi remote times out | Check whether the TV’s address changed or it went into standby. Turn it on with its original remote and retry. For a changed address, add a new remote. |
| Google TV pairing fails | Confirm Android TV Remote Service is available on the TV. Start pairing again and enter the current six-character code. If the app reports a changed TV identity, verify the address on the intended TV before using **Pair again**. Pairing uses TCP 6467 and controls use TCP 6466. |
| Samsung denies access, or LG never prompts | Keep the TV awake and watch for the approval request when you press a control. Check the TV’s device-access settings for a previously denied request. Samsung needs its local WebSocket on port 8001 and LG needs SSAP on port 3000. |
| A Roku command returns an HTTP error | Check **Control by mobile apps** on the Roku and verify the address belongs to that player. Roku uses TCP 8060. |
| An IR command shows **Sent** but the appliance does nothing | Check line of sight, point the emitter directly at the receiver, and try the exact model profile. IR provides no acknowledgement from the appliance. For AC, confirm the 144-bit protocol and the displayed power setting. |
| The USB adapter is busy or unrecognized | Close other apps using it, reconnect with a USB data cable, and grant USB access. Check the supported adapter protocols under [infrared setup](#connect-an-infrared-appliance). |
| An MQTT command has no visible effect | Verify the broker address, credentials, publish permission, and exact command topic. Confirm the device subscribes there and accepts literal `ON` and `OFF` payloads. For TLS, use a hostname that matches a certificate trusted by the phone. |
