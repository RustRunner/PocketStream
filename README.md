  <div align="center">                                                                                                                                                        
    <img src="https://github.com/user-attachments/assets/23005a47-d69c-4d61-b01a-1a88268bfaee" width="200" />
    <h1>PocketStream</h1>                                                                                                                                                     
    <p>UDP/RTSP video streaming for Android</p>             
  </div>

PocketStream is a professional-grade Android video utility for direct IP camera monitoring and relay. It transforms your
  phone into a portable control center, offering low-latency UDP/RTSP playback, high-quality media capture, and a
  token-protected RTSP re-streaming server for sharing local camera feeds over WiFi or Cellular.

## Features

- **USB and Ethernet tethering** — Finds the camera on a direct network connection to your phone without a router.
- **Live View** — Real-time video streaming powered by LibVLC with fullscreen landscape mode.
- **Screenshots & Recording** — Capture stills or record video directly from the live stream.
- **Camera Config** — Launch the camera's web interface for settings from within the app.
- **RTSP Re-streaming** — Re-broadcast the camera feed as a token-protected RTSP stream, accessible to other devices over WiFi or cellular.
- **VPN Support (Tailscale, ZeroTier, WireGuard, …)** — When any VPN is active on the phone, the app automatically shares the stream on the VPN address (and shows which network it picked), providing an additional layer of security. With no VPN, it falls back to the Wi-Fi address for LAN viewing.
- **Bandwidth & Uptime Monitoring** — Real-time tracking of server uptime and outbound bandwidth (kbps/Mbps), providing instant feedback on stream health and network performance.
  
## Prerequisites

- Android 8.0+ (API 26)
- For USB tethering, use a USB data cable and a video source that can act as a USB host and use the phone as a network adapter. A USB webcam alone does not provide an IP stream.
- For Ethernet tethering, use a USB-to-Ethernet adapter and an Ethernet cable.
- **IP Camera Setup:** Ensure the camera is set to **DHCP** (so the phone can assign it an IP).
- **VLC Media Player:** Recommended for remote viewing on other devices.
- A VPN such as [Tailscale](https://tailscale.com/) or [ZeroTier](https://www.zerotier.com/) (optional, for remote RTSP access over VPN)

## Build

> **Note:** This app was originally developed on an NVIDIA DGX Spark running ARM64 (aarch64) Linux, using a custom ARM64-native AAPT2 binary. The build has since been refactored to be portable: `./gradlew assembleDebug` works out of the box on standard x86_64 machines, and no machine-specific paths are committed. If you're building on an ARM64 host, set `android.aapt2FromMavenOverride=/path/to/arm64/aapt2` in your untracked `~/.gradle/gradle.properties` to restore the custom-toolchain setup.

```bash
./gradlew assembleDebug
```

The APK will be at `app/build/outputs/apk/debug/app-debug.apk`.

For a signed release build, create a `keystore.properties` file in the project root:

```properties
storeFile=path/to/keystore.jks
storePassword=your_store_password
keyAlias=your_key_alias
keyPassword=your_key_password
```

Then run:

```bash
./gradlew assembleRelease
```

### Smaller APKs for direct download

The default build still produces one universal APK. To build smaller downloads for each processor type and a compressed universal APK, run

```bash
./gradlew assembleRelease -PsplitByAbi=true -PcompressNativeLibs=true
```

Choose **one** APK from `app/build/outputs/apk/release/`. Match its CPU architecture (ABI) to the output of `adb shell getprop ro.product.cpu.abi`, or use `app-universal-release.apk` if unsure. Each APK includes the full set of LibVLC codecs for the processors it supports. Use `assembleDebug` with the same flags for test builds.

- For the smallest installed footprint, use `-PsplitByAbi=true` alone. Android loads the native libraries directly from the matching APK.
- For a smaller single download that supports all four architectures, use `-PcompressNativeLibs=true` alone. Android extracts the device's libraries during installation, so allow extra storage for the extracted files.

## General Setup (Common to all modes)
1. Connect the phone to the video source with the USB data cable or Ethernet adapter.
2. In Android **Settings > Network & Internet > Hotspot & tethering**, turn on **USB tethering** for a direct USB cable or **Ethernet tethering** for the adapter.
3. Open PocketStream and check the **Tethering** card. If needed, tap **Refresh** after the phone assigns an IPv4 address. If both links are ready, PocketStream uses Ethernet first.
4. Tap **Connect** to find the camera. Tap **Browser** to open its web interface if needed.

After switching cables or tethering modes, refresh and tap **Connect** again. For UDP input, check the new **Phone IP** before sending video.
   
---

## <img src="https://github.com/user-attachments/assets/8496f45e-fc56-437f-8c12-5d708c0bcb44" height="28" style="vertical-align: middle;" alt="RTSP Icon"> Mode A: RTSP Input (Standard)

*Best for modern cameras (Amcrest, Hikvision, Dahua, etc.)*

1. **Set Credentials:** Open the **Settings Drawer** and enter the camera’s RTSP Port, Path (e.g., `/live/ch0`), and login credentials.
2. **Start Stream:** Tap **Launch Stream** to pull the video from the camera.
   
## <img src="https://github.com/user-attachments/assets/b939923f-f954-452d-969d-fe60e0993f68" height="28" style="vertical-align: middle;" alt="UDP Icon"> Mode B: Raw UDP Input (Legacy/Fallback)

*Best for specialized hardware or cameras that "Push" video.*

1. Note the **Phone IP** displayed in the **Video Stream** section of the app.
2. **Configure Camera:** In the camera’s web interface, set the **UDP Destination IP** to your phone’s IP and port `8600`.
3. **Start Stream:** Tap **Launch Stream** to listen for incoming video.

---

## Remote Viewing & Re-streaming
PocketStream can act as a secure gateway to share your local camera with the world.

1. **Enable Server:** In Settings, toggle **RTSP Server** to ON.
2. **Security:** A unique **Stream Token** is generated automatically. Use the "Regenerate" button to cycle this token at any time.

   > **What the token does (and doesn't do):** the token keeps the stream path secret, but RTSP itself is cleartext and unauthenticated — anyone who can observe traffic on the network can recover the URL. The server advertises and binds the selected address (the active VPN when one is up, otherwise Wi-Fi — never cellular). For viewing across untrusted networks, share the stream over a VPN so the transport is encrypted end-to-end.
3. **VPN (Tailscale, ZeroTier, WireGuard, …):**
    - Install and sign into your VPN app on the phone; connect the same VPN on the viewing device.
    - PocketStream detects the active VPN automatically and shows it under the URL (e.g. "Sharing via Tailscale (VPN)"). Keep only one VPN active at a time — Android enforces this anyway.
    - Share the **RTSP URL** (found in the RTSP Server card, or via the QR button) with anyone on your VPN network.
    - They can paste that URL into VLC — or scan the QR code — to watch the live stream remotely.
    - If you toggle the VPN while the server is running, the card shows a "Network changed" warning: restart the server to get a URL on the new network.
    - **Troubleshooting — connects but no video:** if the viewer's VLC opens the URL but shows no picture, enable **RTP over RTSP (TCP)** in the viewer's VLC settings (Settings → Advanced on Android). This carries the video inside the RTSP TCP connection, which survives any tunnel MTU.

---

  ## Plug and play

<img width="1524" height="1137" alt="Screenshot from 2026-02-17 23-37-24" src="https://github.com/user-attachments/assets/6c5833ee-c03f-4433-8839-d8171b220cd0" />

  ## Screenshots

  ### Initial Connection
  <table>
    <tr>
      <td><img src="https://github.com/user-attachments/assets/d00af848-cafd-4c48-8478-1a52484ebf99" width="320" /></td>
      <td><img src="https://github.com/user-attachments/assets/3e72269d-9ac7-48a4-b016-b10fdd6d9817" width="320" /></td>
      <td><img src="https://github.com/user-attachments/assets/f694df60-229d-440d-8e11-35a425136273" width="320" /></td>
    </tr>
  </table>

  ### Fullscreen Player
  <table>
    <tr>    
      <td><img src="https://github.com/user-attachments/assets/8ff1794f-3b1b-4c20-a3f1-2ba4d064fa4e" width="500" /></td>
      <td><img src="https://github.com/user-attachments/assets/05fc2f76-1fda-4e43-85a5-ac33644fce55" width="500" /></td>                                                  
    <tr>
      <td><img src="https://github.com/user-attachments/assets/4426c37d-f102-4fd6-9371-6cc46af01377" width="500" /></td>
      <td><img src="https://github.com/user-attachments/assets/82a8ac4a-9516-40bf-865a-850cb3a96ffc" width="500" /></td>  
  </table>

### Re-streaming
  <table>                                                                                                                                                                   
    <tr>                                                                                                                                                                      
      <td><img src="https://github.com/user-attachments/assets/34a4a3d4-096b-4081-bfb8-3cca79ecd8d3" width="320" /></td>
      <td><img src="https://github.com/user-attachments/assets/1d4adfec-c394-4260-bc37-254aa26dfe94" width="320" /></td>                                                  
    </tr> 
  </table>

### Receiving in VLC
  <table>    
    <tr>
      <td><img src="https://github.com/user-attachments/assets/fa127fff-a8c0-46c6-a2b4-292b904327cc" width="320" /></td>
      <td><img src="https://github.com/user-attachments/assets/d8c809a7-2bad-4543-9ffb-bb911ca5fc9d" width="320" /></td>
    </tr>
  </table>
  
### Receiving in ATAK
  <table>                                                                                                                                                                     
    <tr>                                                                                                                                                                      
      <td><img src="https://github.com/user-attachments/assets/34d89e12-6f0c-44c4-ad5e-9314781276b2" width="500" /></td>
      <td><img src="https://github.com/user-attachments/assets/607d292d-f7ce-46d9-bb68-dad769a75252" width="500" /></td>                                                      
    </tr>                                                                                                                                                                     
  </table>


## License


This project is licensed under the [GNU General Public License v3.0](LICENSE).

### Third-Party Libraries

| Library | License |
|---|---|
| [LibVLC](https://www.videolan.org/vlc/libvlc.html) | LGPL-2.1+ |
| AndroidX | Apache 2.0 |
| Material Components | Apache 2.0 |
| Kotlin Coroutines | Apache 2.0 |
| [ZXing Core](https://github.com/zxing/zxing) | Apache 2.0 |
