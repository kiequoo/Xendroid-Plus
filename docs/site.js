// Xenia360 website: screenshot tour, lightbox, latest-release links, reveal on scroll.
(() => {
  const REPO = "jaylex32/Xenia360";

  // ---- Screenshot tour (NXE-style "blades") ----
  const shots = [
    ["home", "Home", "Home: your newest games up front, with each game's own background art."],
    ["games", "My Games", "My Games: the cover carousel, with depth, reflections and animated selection."],
    ["grid", "Grid", "Grid view: your whole collection at a glance. Press START to switch."],
    ["details", "Game page", "The game page: playtime, compatibility, settings, patches, updates, saves and achievements."],
    ["achievements", "Achievements", "Achievements and gamerscore, read from the game itself, even before you play."],
    ["patches", "Patches", "Game patches: switch them on per game, straight from the game page."],
    ["guide", "Guide", "The guide: jump anywhere, check the emulator, or quit back to the dashboard."],
    ["xsettings", "Xenia settings", "Xenia settings: 37 emulator options, globally or per game, without touching your config files."],
    ["gamerpic", "Gamer pictures", "Pick a gamer picture for your offline profile, or use your own."],
    ["settings", "Settings", "Settings: emulators, profiles, library folders, Steam shortcut, sounds and more."],
  ];
  const track = document.querySelector(".blade-track");
  const img = document.getElementById("stage-img");
  const caption = document.getElementById("stage-caption");
  const progress = document.querySelector(".progress");
  let index = 0, timer = null, auto = true;

  shots.forEach(([key, label], i) => {
    const b = document.createElement("button");
    b.className = "blade";
    b.type = "button";
    b.setAttribute("role", "tab");
    b.textContent = label;
    b.addEventListener("click", () => { stopAuto(); show(i); });
    track.appendChild(b);
    // Warm the cache so switching is instant.
    const pre = new Image(); pre.src = `screenshots/${key}.webp`;
  });

  function show(i) {
    index = (i + shots.length) % shots.length;
    const [key, label, text] = shots[index];
    track.querySelectorAll(".blade").forEach((b, j) => b.setAttribute("aria-selected", String(j === index)));
    track.children[index].scrollIntoView({ block: "nearest", inline: "center", behavior: "smooth" });
    img.classList.add("swap");
    setTimeout(() => {
      img.src = `screenshots/${key}.webp`;
      img.alt = text;
      caption.textContent = text;
      img.classList.remove("swap");
    }, 220);
    if (auto) restartProgress();
  }
  function restartProgress() {
    progress.classList.remove("run"); void progress.offsetWidth; progress.classList.add("run");
    clearTimeout(timer);
    timer = setTimeout(() => show(index + 1), 6000);
  }
  function stopAuto() { auto = false; clearTimeout(timer); progress.classList.remove("run"); }
  document.querySelectorAll(".glyph-btn").forEach(b =>
    b.addEventListener("click", () => { stopAuto(); show(index + Number(b.dataset.step)); }));

  // Start the tour only once it scrolls into view.
  const stage = document.querySelector(".showcase");
  let started = false;
  new IntersectionObserver(([e]) => {
    if (e.isIntersecting && !started) { started = true; show(0); }
  }, { threshold: .35 }).observe(stage);
  // Fill the caption right away in case the tour hasn't started.
  caption.textContent = shots[0][2];
  track.children[0].setAttribute("aria-selected", "true");

  // LB / RB on the keyboard (Q / E, or arrow keys while the tour has focus).
  document.addEventListener("keydown", e => {
    if (document.getElementById("lightbox").open) {
      if (e.key === "ArrowRight") { show(index + 1); openLightbox(); }
      if (e.key === "ArrowLeft") { show(index - 1); openLightbox(); }
      return;
    }
    if (!stage.contains(document.activeElement)) return;
    if (e.key === "ArrowRight") { stopAuto(); show(index + 1); }
    if (e.key === "ArrowLeft") { stopAuto(); show(index - 1); }
  });

  // ---- Lightbox ----
  const box = document.getElementById("lightbox");
  const boxImg = document.getElementById("lightbox-img");
  function openLightbox() {
    const [key, , text] = shots[index];
    boxImg.src = `screenshots/${key}.webp`; boxImg.alt = text;
    if (!box.open) box.showModal();
  }
  document.querySelector(".stage-frame").addEventListener("click", () => { stopAuto(); openLightbox(); });
  box.addEventListener("click", () => box.close());

  // ---- Sticky nav shadow ----
  const nav = document.querySelector(".nav");
  const onScroll = () => nav.classList.toggle("scrolled", window.scrollY > 10);
  window.addEventListener("scroll", onScroll, { passive: true }); onScroll();

  // ---- Reveal on scroll ----
  const revealables = document.querySelectorAll(".section-head, .card, .strip, .stage, .controller > *, .patches > *, .dl-card, .support-inner, details");
  const io = new IntersectionObserver(entries => entries.forEach(e => {
    if (e.isIntersecting) { e.target.classList.add("in"); io.unobserve(e.target); }
  }), { threshold: .12 });
  revealables.forEach((el, i) => { el.classList.add("reveal"); el.style.transitionDelay = `${(i % 3) * 70}ms`; io.observe(el); });

  // ---- Platform detection: suggest the right download ----
  const ua = navigator.userAgent;
  const os = /Windows/i.test(ua) ? "windows" : /Linux|X11/i.test(ua) && !/Android/i.test(ua) ? "linux" : null;
  if (os) {
    document.querySelector(`.dl-card[data-os="${os}"]`)?.classList.add("suggested");
    const label = document.querySelector("[data-primary-label]");
    if (label) label.textContent = os === "windows" ? "Download for Windows" : "Download for Linux";
  }

  // ---- Latest release: version number and direct download links ----
  fetch(`https://api.github.com/repos/${REPO}/releases/latest`, { headers: { Accept: "application/vnd.github+json" } })
    .then(r => (r.ok ? r.json() : Promise.reject(r.status)))
    .then(rel => {
      const version = (rel.tag_name || "").replace(/^v/, "");
      if (version) {
        document.querySelectorAll("[data-version]").forEach(el => (el.textContent = `Version ${version}`));
        document.querySelectorAll("[data-version-short]").forEach(el => (el.textContent = version));
      }
      const find = re => (rel.assets || []).find(a => re.test(a.name));
      const assets = { windows: find(/windows.*\.zip$/i), linux: find(/linux.*\.tar\.gz$/i) };
      for (const [key, asset] of Object.entries(assets)) {
        if (!asset) continue;
        document.querySelectorAll(`[data-asset="${key}"]`).forEach(a => {
          a.href = asset.browser_download_url;
          const mb = (asset.size / 1048576).toFixed(0);
          a.innerHTML = `Download for ${key === "windows" ? "Windows" : "Linux"} <span class="size">· ${mb} MB</span>`;
        });
      }
    })
    .catch(() => { /* Offline or rate-limited: the buttons keep pointing at the Releases page. */ });
})();
