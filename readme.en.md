<p align="center">
  <a href="readme.md">简体中文</a> · <strong>English</strong>
</p>

[![Watch the 60-second FolderSpan demo in English. Copy a phone album to a laptop and a NAS in one task.](docs/readme/folderspan-en.png)](#video-demo)

<p align="center">
  <strong><a href="https://github.com/Qqv0V6ge/FolderSpan/releases/latest">Download</a></strong> ·
  <a href="https://folderspan.com/en/docs/client/next/intro/">Guide</a> ·
  <a href="#build-from-source">Build</a> ·
  <a href="#video-demo">Video</a>
</p>

**[FolderSpan](https://folderspan.com/en/)** is an open-source, cross-platform file manager. Browse local folders, connected devices and network storage from one sidebar. **You can manage local files without signing in.**

## Copy photos to a laptop and a NAS in one task

1. [Connect your phone and laptop](https://folderspan.com/en/docs/client/next/tutorial-extras/device/device_manage/), then [add the NAS share](https://folderspan.com/en/docs/client/next/tutorial-extras/network/). Check that you have write access to both destinations.
2. Open the album on your phone, select the photos and choose [Copy to](https://folderspan.com/en/docs/client/next/tutorial-basics/copy-to/). Add both the laptop folder and the NAS share to the same task.
3. Check each destination in the task list. If the laptop finishes and the NAS drops offline, **retry just the NAS** once it reconnects. The copy on your laptop stays intact.

## Share the originals with a QR code

Join the same local network, select the photos or folder and start [link sharing](https://folderspan.com/en/docs/client/next/tutorial-extras/share/http/). Friends can scan the code or open the link in a browser. Once you grant access, they can download the files without installing an app. Keep the sending device online and the sharing service running until everyone finishes.

<details>
<summary>See both sides of a transfer (Chinese interface)</summary>

<table>
  <tr>
    <th width="50%">Sender in FolderSpan</th>
    <th width="50%">Recipient in a browser</th>
  </tr>
  <tr>
    <td><img src="docs/readme/http_share.png" width="100%" alt="Sharing screen with a QR code, local address and service status"></td>
    <td><img src="docs/readme/http_share_open_url.png" width="100%" alt="Shared folders and files in a browser"></td>
  </tr>
</table>

</details>

## Video demo

https://github.com/user-attachments/assets/fface1cc-4ca3-4c3f-be53-0b2a2c5322b1

[Download the English video (MP4 · 1080p · 60 seconds)](https://raw.githubusercontent.com/Qqv0V6ge/FolderSpan/master/docs/readme/folderspan-en.mp4)

## Everyday tasks

| Task | How to do it |
| --- | --- |
| Organize files | Switch between list and grid views, search, filter or rename files. Bookmark a folder or return to it from your recent locations. |
| Browse remote folders | Add an SMB, SFTP, FTP, WebDAV or S3 connection in [Network management](https://folderspan.com/en/docs/client/next/tutorial-extras/network/), then open it from the sidebar. |
| Schedule an album backup | Open **Toolbox → [Sync management](https://folderspan.com/en/docs/client/next/tutorial-extras/sync/)**. Choose two folders, preview the changes and run the task manually to check the direction before scheduling it. |
| Save a download to a folder | Copy a direct file URL, choose **Download from link** and pick a destination. Track progress in the [Download manager](https://folderspan.com/en/docs/client/next/tutorial-basics/download-manager/). Resuming depends on server support and whether the source file has changed. |

Available protocols and folders depend on the platform, device permissions and server settings.

## Download and install

Open **Assets** on the [latest GitHub release](https://github.com/Qqv0V6ge/FolderSpan/releases/latest). Look for `no-pro` in the filename for the standard edition. Desktop installers include a Java runtime. The video shows the development version. Check the release notes for features and packages available in each release.

| Platform | What to choose |
| --- | --- |
| Android | Install an APK on Android 8.0 or later. Choose `universal` if you don't know the architecture. |
| Windows | Choose x64 for most Intel and AMD PCs, or ARM64 for Windows on Arm. |
| macOS | Check **About This Mac**. Choose ARM64 for Apple silicon or x64 for Intel. |
| Linux | Pick a DEB or RPM for your distribution, or a TAR.GZ for your architecture. |
| iOS | Test builds use TestFlight. Check the release notes for availability. |

### Manage a server from a browser

Run [FolderSpanHeadless](https://github.com/Qqv0V6ge/FolderSpanHeadless), the companion Rust host, on a server or an always-on computer. Extract the portable archive, start `./folderspan-headless` (`folderspan-headless.exe` on Windows) and follow the terminal prompts to create an access key. Open the printed address in a browser and sign in with the key. Keep the host running, the page open and the session connected while tasks run.

The standard portable package includes the web interface. For a separate deployment, use a matching JS or Wasm build. Before migrating from the old JVM host, stop it and back up its data. The Rust host has its own state directory, access keys and TLS certificates.

## What's in this repository

The standard edition includes local file management, device connections, network storage, transfers, sharing and folder sync. **You can build it without any private submodules.**

The official Google Drive and Dropbox sign-in options marked Pro in the video require the Pro client. Pro also adds plugin support, the [plugin marketplace](https://plugin.folderspan.com/market) and membership services. Use [FolderSpan Studio](https://plugin.folderspan.com/studio) to develop and preview plugins.

## Build from source

FolderSpan uses Kotlin Multiplatform and Compose Multiplatform. Install a full **JDK 17** and **Android SDK Platform 37.1**. Set `JAVA_HOME` and `ANDROID_HOME`, or specify the SDK path with `sdk.dir` in the root `local.properties`. Desktop and web builds also read the Android SDK during configuration.

Run the standard desktop app with the included Gradle Wrapper.

```bash
git clone https://github.com/Qqv0V6ge/FolderSpan.git
cd FolderSpan
./gradlew --no-daemon -PincludeProMain=false -PfolderspanBuildType=release :app:desktopApp:run
```

On Windows, replace `./gradlew` with `.\gradlew.bat`. The `folderspanBuildType=release` property selects the production service environment. The Android task determines whether the APK is a debug or release build.

<details>
<summary>Build an Android debug APK</summary>

```bash
./gradlew --no-daemon -PincludeProMain=false -PfolderspanBuildType=release :app:androidApp:assembleDebug
```

Find the APK in `app/androidApp/build/outputs/apk/debug/`.

</details>

<details>
<summary>Start the web development server</summary>

Choose one target for your browser and open the local URL printed by Gradle.

```bash
# JavaScript
./gradlew --no-daemon -PincludeProMain=false -PfolderspanBuildType=release :app:webApp:jsBrowserDevelopmentRun

# WebAssembly
./gradlew --no-daemon -PincludeProMain=false -PfolderspanBuildType=release :app:webApp:wasmJsBrowserDevelopmentRun
```

</details>

<details>
<summary>Source layout, GitHub Actions and Pro builds</summary>

- [core](core/) contains file operations, device connections, network protocols and persistence. [app/shared](app/shared/) contains the shared UI.
- Platform entry points live in [Android](app/androidApp/), [desktop](app/desktopApp/), [web](app/webApp/) and [iOS](app/iosApp/). Building for iOS also requires macOS, Xcode and CocoaPods.
- Choose a platform and architecture in [Build Preview](https://github.com/Qqv0V6ge/FolderSpan/actions/workflows/build-preview.yml). Preview artifacts remain available for 14 days. [Build and Release](https://github.com/Qqv0V6ge/FolderSpan/actions/workflows/build-release.yml) runs manually or on version tags. To check a build, select a branch and disable `create_draft`.
- Developers with access to both private repositories can run `git submodule update --init proMain plugin` and build with `-PincludeProMain=true`. CI uses `PROMAIN_REPOSITORY_TOKEN` and `PLUGIN_REPOSITORY_TOKEN` respectively. Configure plugin verification keys with `FOLDERSPAN_PLUGIN_PLATFORM_PUBLIC_KEYS`.

</details>

## Feedback and support

When [reporting an issue](https://github.com/Qqv0V6ge/FolderSpan/issues), include the app version, operating system, steps to reproduce, expected behavior and actual result. Remove private paths, access keys and account details from screenshots and logs. You can also [support FolderSpan on Afdian](https://afdian.com/a/folderspan).

## License

FolderSpan's own code in the standard edition is licensed under the [Apache License 2.0](LICENSE). The private `proMain` and `plugin` submodules are excluded. See [licensing scope](LICENSING.md) and [third-party notices](THIRD_PARTY_NOTICES.txt).
