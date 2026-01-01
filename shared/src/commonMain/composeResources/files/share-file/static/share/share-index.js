document.addEventListener("DOMContentLoaded", function() {
  const floatingBtn = document.getElementById("floatingBatchDownloadBtn");
  const modalOverlay = document.getElementById("batchDownloadModal");
  const modalDialog = modalOverlay ? modalOverlay.querySelector(".modal") : null;
  const closeBtn = document.getElementById("closeModal");
  const downloadBtn = document.getElementById("downloadScript");

  if (!floatingBtn || !modalOverlay || !modalDialog || !closeBtn) {
    return;
  }

  const tabs = Array.from(modalOverlay.querySelectorAll(".tab"));
  const panels = Array.from(modalOverlay.querySelectorAll(".script-panel"));
  const focusableSelectors = 'a[href], button:not([disabled]), textarea, input, select, [tabindex]:not([tabindex="-1"])';

  let previouslyFocusedElement = null;
  let currentTab = "";
  let currentExt = "";

  const setActiveTab = (tab) => {
    if (!tab) {
      currentTab = "";
      currentExt = "";
      return;
    }

    currentTab = tab.getAttribute("data-tab") || "";
    currentExt = tab.getAttribute("data-ext") || "";

    tabs.forEach((t) => {
      const isActive = t === tab;
      t.classList.toggle("tab--active", isActive);
      t.setAttribute("aria-selected", isActive ? "true" : "false");
      t.setAttribute("tabindex", isActive ? "0" : "-1");
    });

    panels.forEach((panel) => {
      const isActive = panel.id === (currentTab ? currentTab + "-script" : "");
      panel.classList.toggle("hidden", !isActive);
      if (isActive) {
        panel.removeAttribute("aria-hidden");
      } else {
        panel.setAttribute("aria-hidden", "true");
      }
    });
  };

  const trapFocus = (event) => {
    if (event.key !== "Tab") {
      return;
    }

    const focusableElements = modalDialog.querySelectorAll(focusableSelectors);
    if (focusableElements.length === 0) {
      return;
    }

    const firstElement = focusableElements[0];
    const lastElement = focusableElements[focusableElements.length - 1];

    if (event.shiftKey && document.activeElement === firstElement) {
      event.preventDefault();
      lastElement.focus();
    } else if (!event.shiftKey && document.activeElement === lastElement) {
      event.preventDefault();
      firstElement.focus();
    }
  };

  const openModal = () => {
    previouslyFocusedElement = document.activeElement;
    modalOverlay.classList.remove("hidden");
    modalOverlay.setAttribute("aria-hidden", "false");
    floatingBtn.setAttribute("aria-expanded", "true");
    modalDialog.focus();
    modalDialog.addEventListener("keydown", trapFocus);

    if (tabs.length > 0) {
      const activeTab = tabs.find((tab) => tab.classList.contains("tab--active")) || tabs[0];
      setActiveTab(activeTab);
      (activeTab || closeBtn).focus();
    } else {
      closeBtn.focus();
    }
  };

  const closeModal = () => {
    modalOverlay.classList.add("hidden");
    modalOverlay.setAttribute("aria-hidden", "true");
    floatingBtn.setAttribute("aria-expanded", "false");
    modalDialog.removeEventListener("keydown", trapFocus);

    if (previouslyFocusedElement instanceof HTMLElement) {
      previouslyFocusedElement.focus();
    }
  };

  floatingBtn.addEventListener("click", openModal);
  closeBtn.addEventListener("click", closeModal);

  modalOverlay.addEventListener("click", function(event) {
    if (event.target === modalOverlay) {
      closeModal();
    }
  });

  document.addEventListener("keydown", function(event) {
    if (event.key === "Escape" && !modalOverlay.classList.contains("hidden")) {
      closeModal();
    }
  });

  tabs.forEach((tab, index) => {
    tab.addEventListener("click", function() {
      setActiveTab(tab);
    });

    tab.addEventListener("keydown", function(event) {
      switch (event.key) {
        case "ArrowRight":
        case "ArrowDown": {
          event.preventDefault();
          if (tabs.length === 0) {
            return;
          }
          const nextIndex = (index + 1) % tabs.length;
          setActiveTab(tabs[nextIndex]);
          tabs[nextIndex].focus();
          break;
        }
        case "ArrowLeft":
        case "ArrowUp": {
          event.preventDefault();
          if (tabs.length === 0) {
            return;
          }
          const prevIndex = (index - 1 + tabs.length) % tabs.length;
          setActiveTab(tabs[prevIndex]);
          tabs[prevIndex].focus();
          break;
        }
        case "Home": {
          event.preventDefault();
          if (tabs.length === 0) {
            return;
          }
          setActiveTab(tabs[0]);
          tabs[0].focus();
          break;
        }
        case "End": {
          event.preventDefault();
          if (tabs.length === 0) {
            return;
          }
          const lastIndex = tabs.length - 1;
          setActiveTab(tabs[lastIndex]);
          tabs[lastIndex].focus();
          break;
        }
        case "Enter":
        case " ": {
          event.preventDefault();
          setActiveTab(tab);
          break;
        }
        default:
          break;
      }
    });
  });

  const initialTab = tabs.find((tab) => tab.classList.contains("tab--active"));
  if (initialTab) {
    setActiveTab(initialTab);
  }

  if (downloadBtn) {
    downloadBtn.addEventListener("click", function() {
      const panelId = currentTab ? currentTab + "-script" : "";
      const scriptElement = panelId ? document.getElementById(panelId) : null;
      const scriptText = scriptElement ? scriptElement.querySelector("pre")?.textContent ?? "" : "";
      const filename = currentExt ? "download_script." + currentExt : "download_script.txt";

      if (!scriptText) {
        return;
      }

      const blob = new Blob([scriptText], { type: "text/plain" });
      const url = window.URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.style.display = "none";
      a.href = url;
      a.download = filename;

      document.body.appendChild(a);
      a.click();

      window.URL.revokeObjectURL(url);
      document.body.removeChild(a);
    });
  }
});
