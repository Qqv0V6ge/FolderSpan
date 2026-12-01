const menuId = "folderspan-download";
const hostName = "com.folderspan.download";

chrome.runtime.onInstalled.addListener(() => {
  chrome.contextMenus.create({
    id: menuId,
    title: chrome.i18n.getMessage("menu"),
    contexts: ["link"],
    targetUrlPatterns: ["http://*/*", "https://*/*"],
  });
});

chrome.contextMenus.onClicked.addListener((info) => {
  if (info.menuItemId !== menuId || !/^https?:\/\//i.test(info.linkUrl || "")) {
    return;
  }

  chrome.runtime.sendNativeMessage(hostName, { id: crypto.randomUUID(), url: info.linkUrl }, (response) => {
    const runtimeError = chrome.runtime.lastError;
    const status = runtimeError ? "unavailable" : response?.status;
    const accepted = status === "accepted";
    const title = accepted ? "menu" : status === "invalidUrl" ? "invalidUrl" : "unavailable";
    chrome.action.setBadgeText({ text: accepted ? "" : "!" });
    chrome.action.setTitle({ title: chrome.i18n.getMessage(title) });
  });
});
