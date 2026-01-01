import {createSvgIcon, getFileMeta} from "./websocket-ui-icons.js";
import {clearChildren} from "./websocket-ui-utils.js";

/**
 * 初始化文件列表 UI 与搜索/下载交互。
 * @param {Object} ctx UI 上下文与依赖集合
 */
export function initFileListModule(ctx) {
  const i18n = ctx.i18n || (typeof globalThis !== "undefined" ? globalThis.I18N : null);
  const searchInput = ctx.searchInput || document.getElementById("searchInput");
  const searchForm = ctx.searchForm || document.getElementById("searchForm");
  if (!Array.isArray(ctx.rawFiles)) {
    ctx.rawFiles = [];
  }

  let activeMenuCloseFn = null;

  
  /**
   * 获取下载提示文案。
   * @param {Object} file 文件信息
   * @returns {string} 提示文案
   */
  function getDownloadMessage(file) {
    const name = file && file.name ? file.name : i18n.labels.fileFallback;
    if (file && file.isDirectory) {
      return i18n.download.startFolder(name);
    }
    return i18n.download.startFile(name);
  }

  
  /**
   * 更新原始文件列表并触发渲染。
   * @param {Array<Object>} files 文件列表
   */
  function updateFileList(files) {
    ctx.rawFiles = Array.isArray(files) ? files.slice() : [];
    applySearchFilter();
  }

  
  /**
   * 获取搜索关键字。
   * @returns {string} 搜索关键字
   */
  function getSearchQuery() {
    if (!searchInput) return "";
    return (searchInput.value || "").trim();
  }

  
  /**
   * 根据关键字过滤文件列表。
   * @param {Array<Object>} files 文件列表
   * @param {string} query 搜索关键字
   * @returns {Array<Object>} 过滤结果
   */
  function filterFiles(files, query) {
    if (!query) return files;
    const lowered = query.toLowerCase();
    return files.filter(function(file) {
      const name = (file && file.name ? file.name : "").toLowerCase();
      const path = (file && file.path ? file.path : "").toLowerCase();
      return name.includes(lowered) || path.includes(lowered);
    });
  }

  
  /**
   * 应用搜索过滤并渲染列表。
   */
  function applySearchFilter() {
    const rawFiles = Array.isArray(ctx.rawFiles) ? ctx.rawFiles : [];
    const query = getSearchQuery();
    const filtered = filterFiles(rawFiles, query);
    renderFileList(filtered, query);
  }

  
  /**
   * 渲染文件列表与空状态。
   * @param {Array<Object>} files 文件列表
   * @param {string} query 搜索关键字
   */
  function renderFileList(files, query) {
    const fileGrid = document.getElementById("fileGrid");
    if (!fileGrid) return;

    clearChildren(fileGrid);

    if (!files || files.length === 0) {
      const empty = document.createElement("div");
      empty.className = "empty-state";
      empty.setAttribute("role", "status");
      empty.setAttribute("aria-live", "polite");
      const icon = createSvgIcon("info", "icon--xl");
      if (icon) {
        empty.appendChild(icon);
      }
      const text = document.createElement("p");
      text.className = "text-muted";
      const hasQuery = !!(query && query.trim());
      text.textContent = hasQuery ? i18n.fileList.emptySearch : i18n.fileList.emptyFolder;
      empty.appendChild(text);
      fileGrid.appendChild(empty);
      return;
    }

    files.forEach(function(file, index) {
      const fileItem = document.createElement("div");
      fileItem.className = "file-card " + (file.isDirectory ? "file-card--directory" : "file-card--file") + " ripple";
      fileItem.setAttribute("data-file-item", "true");
      fileItem.setAttribute("role", "button");
      fileItem.setAttribute("tabindex", "0");

      fileItem.dataset.path = file.path || ("/" + file.name);
      fileItem.dataset.isDirectory = file.isDirectory ? "true" : "false";
      if (typeof file.size === "number") {
        fileItem.dataset.size = String(file.size);
      }

      fileItem.addEventListener("click", function() {
        if (file.isDirectory && fileItem.dataset.path) {
          listPath(fileItem.dataset.path);
          return;
        }
        if (!file.isDirectory && ctx.requestFileDownload) {
          ctx.showSnackbar(getDownloadMessage(file));
          ctx.requestFileDownload(file).catch(function(error) {
            console.error(i18n.download.requestFailed, error);
          });
        }
      });

      fileItem.addEventListener("keydown", function(event) {
        if (event.key !== "Enter" && event.key !== " ") return;
        event.preventDefault();
        fileItem.click();
      });

      const content = document.createElement("div");
      content.className = "file-card__content";

      const icon = document.createElement("div");
      icon.className = "file-card__icon";
      const iconSvg = createSvgIcon(file.isDirectory ? "folder" : "file");
      if (iconSvg) {
        icon.appendChild(iconSvg);
      }

      const textWrap = document.createElement("div");
      textWrap.className = "file-card__text";

      const title = document.createElement("span");
      title.className = "file-card__title";
      title.textContent = file.name || i18n.labels.unnamed;

      const meta = document.createElement("span");
      meta.className = "file-card__meta";
      meta.textContent = getFileMeta(file);

      textWrap.appendChild(title);
      textWrap.appendChild(meta);
      content.appendChild(icon);
      content.appendChild(textWrap);
      fileItem.appendChild(content);

      fileItem.style.animationDelay = Math.min(index * 30, 300) + "ms";

      const actions = document.createElement("div");
      actions.className = "file-card__actions";
      actions.addEventListener("click", function(e) { e.stopPropagation(); });

      appendMoreMenu(actions, file, fileItem);
      fileItem.appendChild(actions);

      fileGrid.appendChild(fileItem);
    });
  }

  
  /**
   * 追加更多操作菜单（下载/删除）。
   * @param {HTMLElement} container 菜单容器
   * @param {Object} file 文件信息
   * @param {HTMLElement} fileCard 文件卡片
   */
  function appendMoreMenu(container, file, fileCard) {
    const menuContainer = document.createElement("div");
    menuContainer.className = "menu-container";

    const menuTrigger = document.createElement("button");
    menuTrigger.type = "button";
    menuTrigger.className = "file-card__action ripple";
    menuTrigger.setAttribute("aria-label", i18n.actions.more);
    const moreIcon = createSvgIcon("moreVert");
    if (moreIcon) {
      menuTrigger.appendChild(moreIcon);
    }

    const menuDropdown = document.createElement("div");
    menuDropdown.className = "menu-dropdown";
    menuDropdown.setAttribute("role", "menu");

    const downloadItem = document.createElement("button");
    downloadItem.type = "button";
    downloadItem.className = "menu-item";
    downloadItem.setAttribute("role", "menuitem");

    const downloadIcon = createSvgIcon("download");
    if (downloadIcon) downloadItem.appendChild(downloadIcon);

    const downloadText = document.createElement("span");
    downloadText.textContent = file.isDirectory ? i18n.actions.packDownload : i18n.actions.download;
    downloadItem.appendChild(downloadText);

    downloadItem.addEventListener("click", function(e) {
      e.stopPropagation();
      closeMenu();
      if (file.isDirectory && ctx.requestFolderDownload) {
        ctx.showSnackbar(getDownloadMessage(file));
        ctx.requestFolderDownload(file).catch(console.error);
      } else if (!file.isDirectory && ctx.requestFileDownload) {
        ctx.showSnackbar(getDownloadMessage(file));
        ctx.requestFileDownload(file).catch(console.error);
      }
    });

    menuDropdown.appendChild(downloadItem);

    const isLocalDevice = !!ctx.selfDeviceId && ctx.currentDeviceId === ctx.selfDeviceId;
    if (isLocalDevice) {
      const deleteItem = document.createElement("button");
      deleteItem.type = "button";
      deleteItem.className = "menu-item menu-item--danger";
      deleteItem.setAttribute("role", "menuitem");

      const deleteIcon = createSvgIcon("delete");
      if (deleteIcon) deleteItem.appendChild(deleteIcon);

      const deleteText = document.createElement("span");
      deleteText.textContent = i18n.actions.delete;
      deleteItem.appendChild(deleteText);

      deleteItem.addEventListener("click", function(e) {
        e.stopPropagation();
        closeMenu();
        const rawPath = file.path || "";
        const normalizedPath = ctx.normalizePath ? ctx.normalizePath(rawPath) : rawPath;
        if (!normalizedPath || normalizedPath === "/") {
          console.warn(i18n.fileList.deletePathInvalid, normalizedPath);
          return;
        }
        if (!ctx.hasLocalEntry || !ctx.removeLocalEntry) {
          console.warn(i18n.fileList.localDeleteUnavailable);
          return;
        }
        const canRemove = ctx.hasLocalEntry(normalizedPath, !!file.isDirectory);
        if (!canRemove) {
          alert(i18n.fileList.localDeleteOnly);
          return;
        }
        if (!confirm(i18n.confirm.deleteItem(file.name))) {
          return;
        }
        const removed = ctx.removeLocalEntry(normalizedPath, !!file.isDirectory);
        if (!removed) {
          console.warn(i18n.fileList.deleteFailed, normalizedPath);
          return;
        }
        if (ctx.currentDeviceId && ctx.selfDeviceId && ctx.currentDeviceId === ctx.selfDeviceId) {
          if (ctx.buildDirectorySnapshot && ctx.updateFileList) {
            const snapshot = ctx.buildDirectorySnapshot(ctx.currentPath || "/");
            ctx.updateFileList(snapshot);
          }
        }
      });

      menuDropdown.appendChild(deleteItem);
    }

    menuContainer.appendChild(menuTrigger);
    menuContainer.appendChild(menuDropdown);
    container.appendChild(menuContainer);

    
    /**
     * 关闭菜单并清理事件监听。
     */
    function closeMenu() {
      if (activeMenuCloseFn === closeMenu) {
        activeMenuCloseFn = null;
      }
      menuDropdown.classList.remove("open");
      if (fileCard) {
        fileCard.classList.remove("menu-open");
      }

      if (menuDropdown.parentNode === document.body) {
        document.body.removeChild(menuDropdown);
        menuContainer.appendChild(menuDropdown);
      }

      menuDropdown.style.position = "";
      menuDropdown.style.top = "";
      menuDropdown.style.left = "";
      menuDropdown.style.right = "";
      menuDropdown.style.width = "";

      document.removeEventListener("click", outsideClickListener);
      window.removeEventListener("scroll", closeMenu, { capture: true });
      window.removeEventListener("resize", closeMenu);
    }

    
    /**
     * 点击菜单外部时关闭菜单。
     * @param {MouseEvent} event 点击事件
     */
    function outsideClickListener(event) {
      if (!menuContainer.contains(event.target) && !menuDropdown.contains(event.target)) {
        closeMenu();
      }
    }

    menuTrigger.addEventListener("click", function(e) {
      e.stopPropagation();
      const isOpen = menuDropdown.classList.contains("open");

      if (activeMenuCloseFn && activeMenuCloseFn !== closeMenu) {
        activeMenuCloseFn();
      }

      if (!isOpen) {
        activeMenuCloseFn = closeMenu;
        menuDropdown.classList.add("open");
        if (fileCard) {
          fileCard.classList.add("menu-open");
        }

        document.body.appendChild(menuDropdown);

        const rect = menuTrigger.getBoundingClientRect();
        menuDropdown.style.position = "fixed";
        menuDropdown.style.top = (rect.bottom + 4) + "px";
        const rightOffset = document.documentElement.clientWidth - rect.right;
        menuDropdown.style.right = rightOffset + "px";
        menuDropdown.style.left = "auto";

        document.addEventListener("click", outsideClickListener);
        window.addEventListener("scroll", closeMenu, { capture: true, once: true });
        window.addEventListener("resize", closeMenu, { once: true });
      } else {
        closeMenu();
      }
    });

    menuDropdown.addEventListener("click", function(e) {
      e.stopPropagation();
    });
  }

  
  /**
   * 显示文件列表加载状态。
   * @param {string} message 自定义提示文案
   */
  function showFileListLoading(message) {
    const fileGrid = document.getElementById("fileGrid");
    if (!fileGrid) return;
    const text = message || i18n.fileList.loading;
    clearChildren(fileGrid);
    const loading = document.createElement("div");
    loading.className = "empty-state";
    loading.setAttribute("role", "status");
    loading.setAttribute("aria-live", "polite");
    const spinnerWrap = document.createElement("div");
    spinnerWrap.className = "waiting-illustration";
    const spinner = document.createElement("div");
    spinner.className = "spinner";
    spinner.setAttribute("role", "presentation");
    spinnerWrap.appendChild(spinner);
    loading.appendChild(spinnerWrap);
    const label = document.createElement("p");
    label.className = "text-muted";
    label.textContent = text;
    loading.appendChild(label);
    fileGrid.appendChild(loading);
  }

  
  /**
   * 显示文件列表错误/提示信息。
   * @param {string} message 提示文案
   */
  function showFileListMessage(message) {
    const fileGrid = document.getElementById("fileGrid");
    if (!fileGrid) return;
    clearChildren(fileGrid);
    const empty = document.createElement("div");
    empty.className = "empty-state";
    empty.setAttribute("role", "status");
    empty.setAttribute("aria-live", "polite");
    const icon = createSvgIcon("info", "icon--xl");
    if (icon) {
      empty.appendChild(icon);
    }
    const text = document.createElement("p");
    text.className = "text-muted";
    text.textContent = message || i18n.fileList.loadFailed;
    empty.appendChild(text);
    fileGrid.appendChild(empty);
  }

  
  /**
   * 显示解密错误提示，并允许重新输入密钥。
   * @param {string} deviceId 设备 ID
   * @param {string} deviceName 设备名称
   * @param {string} message 提示文案
   */
  function showCryptoError(deviceId, deviceName, message) {
    const fileGrid = document.getElementById("fileGrid");
    if (!fileGrid) return;
    clearChildren(fileGrid);
    const empty = document.createElement("div");
    empty.className = "empty-state empty-state--action";
    empty.setAttribute("role", "status");
    empty.setAttribute("aria-live", "polite");
    const icon = createSvgIcon("info", "icon--xl");
    if (icon) {
      empty.appendChild(icon);
    }
    const text = document.createElement("p");
    text.className = "text-muted";
    text.textContent = message || i18n.crypto.decryptFailedShort;
    empty.appendChild(text);

    if (deviceId && typeof ctx.openCryptoPrompt === "function") {
      const actions = document.createElement("div");
      actions.className = "empty-state__actions";
      const button = document.createElement("button");
      button.className = "btn btn--outlined";
      button.textContent = i18n.actions.editKey;
      button.addEventListener("click", function() {
        ctx.openCryptoPrompt(deviceId, deviceName, i18n.crypto.retryKey, function() {
          if (ctx.showFileListLoading) {
            ctx.showFileListLoading(i18n.fileList.loadingFolder);
          }
          if (ctx.socket && ctx.socket.readyState === WebSocket.OPEN) {
            ctx.socket.send(JSON.stringify({
              type: "SWITCH_DEVICE",
              deviceId: deviceId
            }));
          } else if (ctx.listPath) {
            ctx.listPath(ctx.currentPath || "/");
          }
        });
      });
      actions.appendChild(button);
      empty.appendChild(actions);
    }

    fileGrid.appendChild(empty);
  }

  
  /**
   * 发送目录列表请求。
   * @param {string} path 目录路径
   */
  function listPath(path) {
    if (!ctx.socket || ctx.socket.readyState !== WebSocket.OPEN || !ctx.currentDeviceId) return;
    showFileListLoading(i18n.fileList.loadingFolder);
    ctx.socket.send(JSON.stringify({
      type: "LIST_PATH",
      deviceId: ctx.currentDeviceId,
      path: path
    }));
  }

  
  /**
   * 更新面包屑导航。
   */
  function updateBreadcrumb() {
    if (!ctx.breadcrumbPath) return;
    const segments = ctx.currentPath === "/"
      ? []
      : ctx.currentPath.replace(/^\/+|\/+$/g, "").split("/");
    const parts = [];
    let agg = "";
    segments.forEach(function(seg) {
      agg += "/" + seg;
      parts.push({ label: seg, path: agg });
    });

    const isRoot = parts.length === 0;
    const fragment = document.createDocumentFragment();

    
    /**
     * 追加面包屑分隔符。
     */
    function appendSeparator() {
      const separator = document.createElement("span");
      separator.className = "breadcrumb-separator";
      separator.setAttribute("aria-hidden", "true");
      const icon = createSvgIcon("chevronRight");
      if (icon) {
        separator.appendChild(icon);
      }
      fragment.appendChild(separator);
    }

    
    /**
     * 追加面包屑节点。
     * @param {string} label 显示文本
     * @param {string|null} path 目标路径
     * @param {boolean} isCurrent 是否为当前节点
     * @param {boolean} includeHomeIcon 是否显示首页图标
     * @returns {HTMLElement} 节点元素
     */
    function appendCrumb(label, path, isCurrent, includeHomeIcon) {
      const isLink = !!path && !isCurrent;
      const crumb = document.createElement(isLink ? "a" : "span");
      const classes = ["breadcrumb-item"];
      if (isLink) {
        classes.push("breadcrumb-item--link");
        crumb.setAttribute("href", path);
        crumb.setAttribute("data-path", path);
      }
      crumb.className = classes.join(" ");
      if (isCurrent) {
        crumb.setAttribute("aria-current", "page");
      }
      if (includeHomeIcon) {
        const homeIcon = createSvgIcon("home");
        if (homeIcon) {
          crumb.appendChild(homeIcon);
        }
      }
      const text = document.createElement("span");
      text.textContent = label;
      crumb.appendChild(text);
      fragment.appendChild(crumb);
      return crumb;
    }

    const rootIsCurrent = isRoot;
    appendCrumb(ctx.ROOT_LABEL, rootIsCurrent ? null : "/", rootIsCurrent, true);

    parts.forEach(function(part, index) {
      appendSeparator();
      const isCurrent = index === parts.length - 1;
      appendCrumb(part.label, isCurrent ? null : part.path, isCurrent, false);
    });

    clearChildren(ctx.breadcrumbPath);
    ctx.breadcrumbPath.appendChild(fragment);

    ctx.breadcrumbPath.querySelectorAll(".breadcrumb-item--link").forEach(function(segEl) {
      const targetPath = segEl.getAttribute("data-path");
      if (!targetPath) return;
      segEl.addEventListener("click", function(event) {
        event.preventDefault();
        listPath(targetPath);
      });
      segEl.addEventListener("keydown", function(event) {
        if (event.key !== "Enter" && event.key !== " ") return;
        event.preventDefault();
        listPath(targetPath);
      });
    });
  }

  /**
   * 更新文件列表。
   * @type {Function}
   */
  ctx.updateFileList = updateFileList;
  /**
   * 显示加载状态。
   * @type {Function}
   */
  ctx.showFileListLoading = showFileListLoading;
  /**
   * 显示提示信息。
   * @type {Function}
   */
  ctx.showFileListMessage = showFileListMessage;
  /**
   * 显示解密错误提示。
   * @type {Function}
   */
  ctx.showCryptoError = showCryptoError;
  /**
   * 请求目录列表。
   * @type {Function}
   */
  ctx.listPath = listPath;
  /**
   * 更新面包屑。
   * @type {Function}
   */
  ctx.updateBreadcrumb = updateBreadcrumb;

  if (searchForm) {
    searchForm.addEventListener("submit", function(event) {
      event.preventDefault();
      applySearchFilter();
    });
  }

  if (searchInput) {
    searchInput.addEventListener("input", function() {
      applySearchFilter();
    });
    searchInput.addEventListener("search", function() {
      applySearchFilter();
    });
  }
}
