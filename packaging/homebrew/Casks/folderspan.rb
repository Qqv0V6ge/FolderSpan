cask "folderspan" do
  arch arm: "arm64", intel: "x64"

  version "2.0.0"
  sha256 arm:   "7e2a5fd6541dac5b40ec8f791f1be72c5333c0873f2d70394de72df1c629477c",
         intel: "a9a3b7f0a95152e9ef178e3e54ec4550464fb9d1a902d396f30c139751a8df7f"

  url "https://github.com/Qqv0V6ge/FolderSpan/releases/download/v#{version}/desktop-macos-#{arch}-pro-FolderSpan-#{version}.pkg"
  name "FolderSpan"
  desc "Cross-platform file manager, remote storage client, and file sharing tool"
  homepage "https://folderspan.com/"

  livecheck do
    url :url
    strategy :github_latest
  end

  depends_on macos: :monterey

  pkg "desktop-macos-#{arch}-pro-FolderSpan-#{version}.pkg"

  uninstall pkgutil: "com.folderspan"

  zap trash: [
    "~/Library/Application Support/FolderSpan",
    "~/Library/Saved Application State/com.folderspan.savedState",
  ]
end
