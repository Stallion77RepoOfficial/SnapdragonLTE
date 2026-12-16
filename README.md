# Snapdragon LTE Lock 1.0

An independent Android 12+ utility for phones with root access and a compatible Qualcomm modem. The app uses `su` and QMI over QRTR. It needs neither Zygisk nor a Samsung service menu. Some Snapdragon devices restrict the required NAS or DMS operations even with root.

## Updating from Sinyal or Snapdragon LTE Lock 0.9

Install the APK over the existing app. Keep the app data until you have unlocked the modem. The application ID remains `app.sinyal` so an update signed with the same key can read the saved lock records. If the old version restricted LTE to a single band, select its data SIM and tap **Unlock** before scanning.

## Controls

- **Scan & Lock** compares recent signal strength, signal quality and variation across LTE cells that the modem can see. It selects an EARFCN and PCI pair, checks that it is still visible and reads the lock back. Registration can take longer than the initial two samples. Only LTE channels supported by the 16-bit lock interface and the band table are candidates.
- **Auto Mode** continues checking signal and mobile data. It pauses during calls, takes a fresh sample if a candidate disappears and allows a brief loss of cell information during handover. After a sustained loss it tries to release the lock and waits 12 seconds before selecting again. Keep the app running while using this mode.
- **Unlock** appears during Auto Mode or when a saved lock is available. It stops monitoring, releases the recorded cell lock and checks for a saved single-band restriction from Sinyal. The app requests the hardware-supported LTE bands only when the saved slot and single band match. It reads the result twice before clearing the old record. An unrecognized selection is left in place. The old format recorded the SIM slot and band only.

The app does not change 5G bands or network mode. A lock can interrupt service and may survive closing the app. Use **Unlock** before switching the data SIM, clearing app data or uninstalling. If the modem rejects a change or cannot confirm it, check the message in the app.

## Access and data

Grant phone access to check call state and allow root when prompted. The app reads the modem directly and requests no Android location permission. Cell identifiers can still reveal approximate location. Lock records stay in private app storage.

Auto Mode checks latency about once a second by opening a TCP connection to `1.1.1.1` on port 443 when the default network is cellular, outside a VPN and not roaming. The endpoint sees the connection's public IP. The app sends no application payload or cell details. Continuous monitoring consumes battery and some mobile data.

## Build and test

Install a JDK with Java 11 compilation support, Android SDK platform 34, Build Tools 36.0.0 and NDK 27.0.12077973. Set `ANDROID_HOME` to the SDK directory. Set `ANDROID_NDK_HOME` if the NDK is elsewhere. Use Bash on macOS or Linux with zip, Python 3 and a host C compiler.

```sh
bash make.sh
bash tests.sh
python3 tests/audit.py build/Snapdragon-LTE-Lock-1.0.apk
```

The SDK build signs a debug APK with the local Android debug key, or generates one in the build directory if absent. The archive contains no signing keys. A different key cannot update a previous installation. The optional Android Gradle project uses `gradle assembleDebug`.

The host tests exercise cell ranking, connection recovery, lock verification and migration using simulated modem replies. The package audit checks the APK for the launcher resources, removed components and test fixtures. Version 1.0 was packaged without running tests. The Fold 7 field report covers version 0.9 only.

The supplied launcher artwork is stored in `src/main/res/drawable-xxxhdpi/launcher_art.png`. Android applies the launcher mask. The themed icon and the Auto Mode notification use a monochrome vector.

## Protocol references

See [qcom-band-menu](https://github.com/Fronsipswu/qcom-band-menu/tree/4da72ab90912a54b1384f7009f526884af5e9397) for cell selection messages and the libqmi [NAS](https://github.com/linux-mobile-broadband/libqmi/blob/main/data/qmi-service-nas.json) and [DMS](https://github.com/linux-mobile-broadband/libqmi/blob/main/data/qmi-service-dms.json) message definitions for LTE preferences and capabilities.
