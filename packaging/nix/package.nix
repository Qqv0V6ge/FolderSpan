{
  lib,
  stdenv,
  fetchurl,
  autoPatchelfHook,
  makeWrapper,
  makeDesktopItem,
  makeFontsConf,
  dejavu_fonts,
  alsa-lib,
  fontconfig,
  freetype,
  libGL,
  xorg,
  glib,
  dbus,
  systemd,
  libdrm,
  libgbm,
  gtk3,
  zlib,
}:
let
  version = "2.0.0";
  sources = {
    x86_64-linux = fetchurl {
      url = "https://github.com/Qqv0V6ge/FolderSpan/releases/download/v${version}/desktop-linux-x64-no-pro-com.folderspan-${version}.tar.gz";
      sha256 = "06f66c8e56386cd6f5cc3604b62230afb4fa2e6b0acd8eac8371714a0b43f185";
    };
    aarch64-linux = fetchurl {
      url = "https://github.com/Qqv0V6ge/FolderSpan/releases/download/v${version}/desktop-linux-arm64-no-pro-com.folderspan-${version}.tar.gz";
      sha256 = "36e7d05f30aef5d85772df5367f9ccadfb679cfbc8aecb911e87677949e9e48c";
    };
  };
  desktopItem = makeDesktopItem {
    name = "folderspan";
    desktopName = "FolderSpan";
    comment = "Manage local and remote files and share across devices";
    exec = "folderspan %U";
    icon = "folderspan";
    terminal = false;
    categories = [ "Utility" "FileManager" "FileTransfer" ];
  };
  runtimeLibraries = [
    stdenv.cc.cc.lib alsa-lib fontconfig freetype libGL
    xorg.libX11 xorg.libXext xorg.libXi xorg.libXrender xorg.libXtst
    xorg.libXcomposite xorg.libXdamage xorg.libXfixes xorg.libXrandr
    glib dbus systemd libdrm libgbm gtk3 zlib
  ];
in
stdenv.mkDerivation {
  pname = "folderspan-bin";
  inherit version;
  src = sources.${stdenv.hostPlatform.system}
    or (throw "Unsupported system: ${stdenv.hostPlatform.system}");
  sourceRoot = ".";
  nativeBuildInputs = [ autoPatchelfHook makeWrapper ];
  buildInputs = runtimeLibraries;
  runtimeDependencies = map lib.getLib runtimeLibraries;
  dontConfigure = true;
  dontBuild = true;
  dontStrip = true;
  postUnpack = ''
    chmod 755 bin/FolderSpan lib/runtime/lib/jspawnhelper lib/runtime/lib/jexec
  '';
  installPhase = ''
    runHook preInstall
    test -x bin/FolderSpan
    mkdir -p "$out/opt/folderspan" "$out/bin" "$out/share/applications" "$out/share/pixmaps"
    cp -a bin lib "$out/opt/folderspan/"
    cp ${desktopItem}/share/applications/folderspan.desktop "$out/share/applications/folderspan.desktop"
    cp lib/FolderSpan.png "$out/share/pixmaps/folderspan.png"
    makeWrapper "$out/opt/folderspan/bin/FolderSpan" "$out/bin/folderspan" \
      --prefix LD_LIBRARY_PATH : "${lib.makeLibraryPath runtimeLibraries}" \
      --set FONTCONFIG_FILE "${makeFontsConf { fontDirectories = [ dejavu_fonts ]; }}"
    runHook postInstall
  '';
  meta = {
    description = "Manage local and remote files and share across devices (standard open-source edition)";
    homepage = "https://folderspan.com/";
    # Standard-edition own code (Apache-2.0) and bundled JRE (GPL-2.0 with Classpath exception);
    # each library's original notice remains under lib/app/resources/licenses and lib/runtime/legal.
    license = [ lib.licenses.asl20 {
      fullName = "GNU GPL version 2 with Classpath exception";
      spdxId = "GPL-2.0-only WITH Classpath-exception-2.0";
      url = "https://openjdk.org/legal/gplv2+ce.html";
      free = true;
      redistributable = true;
    } ];
    sourceProvenance = with lib.sourceTypes; [ binaryNativeCode binaryBytecode ];
    mainProgram = "folderspan";
    platforms = [ "x86_64-linux" "aarch64-linux" ];
  };
}
