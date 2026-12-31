document.documentElement.classList.add("js");

const header = document.querySelector("[data-header]");
const nav = document.querySelector("[data-nav]");
const navToggle = document.querySelector("[data-nav-toggle]");

const updateHeader = () => {
  header?.classList.toggle("scrolled", window.scrollY > 12);
};

const closeNavigation = () => {
  nav?.classList.remove("open");
  navToggle?.setAttribute("aria-expanded", "false");
  document.body.style.removeProperty("overflow");
};

navToggle?.addEventListener("click", () => {
  const isOpen = navToggle.getAttribute("aria-expanded") === "true";
  navToggle.setAttribute("aria-expanded", String(!isOpen));
  nav?.classList.toggle("open", !isOpen);
  document.body.style.overflow = isOpen ? "" : "hidden";
});

nav?.querySelectorAll("a").forEach((link) => {
  link.addEventListener("click", closeNavigation);
});

window.addEventListener("keydown", (event) => {
  if (event.key === "Escape" && navToggle?.getAttribute("aria-expanded") === "true") {
    closeNavigation();
    navToggle.focus();
  }
});
window.matchMedia("(min-width: 761px)").addEventListener("change", closeNavigation);

const revealLinkedSection = () => {
  if (!document.body.matches(".wiki-page, .home-page")) return;
  const target = document.getElementById(window.location.hash.slice(1));
  let ancestor = target;
  let opened = false;
  while (ancestor) {
    if (ancestor instanceof HTMLDetailsElement && !ancestor.open) {
      ancestor.open = true;
      opened = true;
    }
    ancestor = ancestor.parentElement;
  }
  if (opened) target.scrollIntoView();
};
window.addEventListener("hashchange", revealLinkedSection);
revealLinkedSection();

window.addEventListener("scroll", updateHeader, { passive: true });
updateHeader();

document.querySelectorAll("[data-year]").forEach((element) => {
  element.textContent = new Date().getFullYear();
});

const releaseApi =
  "https://api.github.com/repos/gongpx20069/hi-mochi/releases/latest";
const releasePath = "/gongpx20069/hi-mochi/releases/";

const trustedReleaseUrl = (value, expectedPath) => {
  const url = new URL(value);
  return url.protocol === "https:" &&
    url.hostname === "github.com" &&
    url.pathname === expectedPath
    ? url.toString()
    : null;
};

const updateLatestRelease = async () => {
  const response = await fetch(releaseApi);
  if (!response.ok) {
    throw new Error(`GitHub Releases returned ${response.status}`);
  }

  const release = await response.json();
  const version = release.tag_name;
  if (
    release.draft ||
    release.prerelease ||
    !/^v1\.0\.[1-9][0-9]*$/.test(version)
  ) {
    throw new Error("GitHub returned an unsupported release");
  }

  const releasePage = trustedReleaseUrl(
    release.html_url,
    `${releasePath}tag/${version}`,
  );
  if (!releasePage) {
    throw new Error("GitHub returned an unexpected release URL");
  }

  const appDownloads = ["arm64-v8a", "armeabi-v7a", "x86", "x86_64", "universal"].map((abi) => {
    const filename = `Mochi-${version}-${abi}.apk`;
    const asset = release.assets?.find((item) => item.name === filename);
    const url = asset && trustedReleaseUrl(
      asset.browser_download_url,
      `${releasePath}download/${version}/${filename}`,
    );
    if (!url) {
      throw new Error(`GitHub release ${version} has no trusted ${abi} APK`);
    }
    return { abi, url };
  });

  const extensionNames = { headset: "Headset", mijia: "Mijia", termux: "Termux", webdav: "WebDAV", homeassistant: "HomeAssistant", workbuddy: "WorkBuddy" };
  const extensionDownloads = Object.entries(extensionNames).map(([extensionId, name]) => {
    const filename = `Mochi-${name}-Extension-${version}.apk`;
    const extension = release.assets.find((item) => item.name === filename);
    const url = extension && trustedReleaseUrl(
      extension.browser_download_url,
      `${releasePath}download/${version}/${filename}`,
    );
    if (!url) {
      throw new Error(`GitHub release ${version} has no trusted ${name} extension`);
    }
    return { extensionId, url };
  });

  document.querySelectorAll("[data-release-version]").forEach((element) => {
    element.textContent = version;
  });
  document.querySelectorAll("[data-release-page]").forEach((element) => {
    element.href = releasePage;
  });
  appDownloads.forEach(({ abi, url }) => {
    const selector = `[data-release-download="${abi}"]` +
      (abi === "arm64-v8a" ? ', [data-release-download=""]' : "");
    document.querySelectorAll(selector).forEach((link) => { link.href = url; });
  });
  extensionDownloads.forEach(({ extensionId, url }) => {
    document.querySelectorAll(`[data-extension-download="${extensionId}"]`).forEach((link) => {
      link.href = url;
    });
  });
};

// A GitHub release may precede its CNB mirror; Chinese links stay on the verified bundle.
if (document.documentElement.lang !== "zh-CN" && document.querySelector("[data-release-download]")) {
  updateLatestRelease().catch((error) => {
    console.warn("Using the bundled release fallback.", error);
  });
}

const reduceMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
const revealItems = document.querySelectorAll(".reveal");

if (reduceMotion || !("IntersectionObserver" in window)) {
  revealItems.forEach((item) => item.classList.add("visible"));
} else {
  const revealObserver = new IntersectionObserver(
    (entries, observer) => {
      entries.forEach((entry) => {
        if (!entry.isIntersecting) return;
        entry.target.classList.add("visible");
        observer.unobserve(entry.target);
      });
    },
    { rootMargin: "0px 0px -8% 0px", threshold: 0.08 },
  );

  revealItems.forEach((item) => revealObserver.observe(item));
}
