"use strict";

const main = document.querySelector("main");
const nav = document.querySelector("#nav");
const notice = document.querySelector("#notice");
const android = window.MoonCatAndroid;
const defaultTorrentio = {
  name: "Torrentio",
  url: "https://torrentio.strem.fun/qualityfilter=4k,brremux/manifest.json",
  types: ["movie", "series"],
};
const builtinProviders = [
  defaultTorrentio,
  { name: "TorrentsDB", url: "https://torrentsdb.com/manifest.json", types: ["movie", "series"] },
  { name: "ThePirateBay+", url: "https://thepiratebay-plus.strem.fun/manifest.json", types: ["movie", "series"] },
];
const tvGlyph = "M3 5h18v13H3z M8 21h8 M7 14c2-2 5-2 7 0 M8 16c1-1 3-1 4 0";
let refreshTvPanel;
let sourceSheet;
let guestLibrary;
const artwork = new Map();
const studioData = new Map();
const sourceRequests = new Map();
const sections = {
  home: ["Home", "m3 10 9-7 9 7v10h-6v-6H9v6H3z"],
  search: ["Search", "M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14zm5 12 4 4"],
  studios: ["Studios", "M3 5h18v14H3z M3 9h18 M7 5v4 M14 5v4"],
  news: ["Live", "M3 5h18v13H3z M8 21h8 M10 9l5 3-5 3z"],
  library: ["My List", "M6 3h12v18l-6-4-6 4z"],
  settings: ["Settings", "M4 7h16m-16 5h16m-16 5h16 M8 5v4m8 1v4m-6 1v4"],
};

const settings = { addons: [], preferred: "hi", list: {}, progress: {}, history: {}, searchHistory: [], preferences: { recommendations:true, homeOrder:"default" } };
let catalogues;
let version = 0;
let lastRoute = "";
let routeHistory = [];
let noticeTimer;
let playerCleanup;
let remoteSave = Promise.resolve();
const positionByRoute = new Map();

function el(tag, props = {}, ...children) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(props)) {
    if (key === "class") node.className = value;
    else if (key === "click") node.addEventListener("click", value);
    else if (value !== null && value !== undefined && value !== false)
      node.setAttribute(key, value === true ? "" : String(value));
  }
  for (const child of children.flat())
    if (child !== null && child !== undefined && child !== false) node.append(child);
  return node;
}

function icon(path) {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("aria-hidden", "true");
  const line = document.createElementNS(svg.namespaceURI, "path");
  for (const [key, value] of Object.entries({
    d: path,
    fill: "none",
    stroke: "currentColor",
    "stroke-width": 1.65,
    "stroke-linecap": "round",
    "stroke-linejoin": "round",
  }))
    line.setAttribute(key, value);
  svg.append(line);
  return svg;
}

function button(label, click, primary = false) {
  return el(
    "button",
    { class: primary ? "button primary" : "button", type: "button", click },
    label,
  );
}

function heading(title, description) {
  return el(
    "header",
    { class: "page-head" },
    el("h1", {}, title),
    description && el("p", { class: "muted" }, description),
  );
}

function status(text, error = false) {
  return el(
    "p",
    { class: error ? "status error" : "status", role: "status" },
    text,
  );
}

function message(text) {
  notice.textContent = text;
  notice.hidden = false;
  clearTimeout(noticeTimer);
  noticeTimer = setTimeout(() => {
    notice.hidden = true;
  }, 3300);
}

function persist() {
  const json = JSON.stringify(guestLibrary ? { ...settings, ...guestLibrary } : settings);
  if (android) {
    try {
      localStorage.setItem("mooncat-v3-client", json);
    } catch {
      message("MoonCat could not save your changes.");
    }
  } else {
    remoteSave = remoteSave
      .catch(() => {})
      .then(() => MoonCat.rpc("save", JSON.parse(json)));
    remoteSave.catch(() => message("MoonCat could not save your changes."));
  }
}

function navigate(route, { replace = false } = {}) {
  const hash = "#/" + route;
  if (location.hash === hash) return;
  if (replace) {
    history.replaceState(null, "", hash);
    renderPage();
  } else {
    routeHistory.push(lastRoute);
    location.hash = hash;
  }
}

function back() {
  if(homeLoading){pendingHomePlay=null;dismissHomeLoading();return true;}
  if (sourceSheet?.open) {
    sourceSheet.close();
    return true;
  }
  if (routeHistory.length) {
    routeHistory.pop();
    history.back();
    return true;
  }
  if (lastRoute !== "home") {
    navigate("home", { replace: true });
    return true;
  }
  return false;
}

window.mooncatBack = back;

function currentRoute() {
  return location.hash.startsWith("#/") ? location.hash.slice(2) : "home";
}

function renderNav(active) {
  if(android) return mobileNav(active);
  for (const [id, item] of Object.entries(sections)) {
    if (android && id === "settings") continue;
    if (nav.querySelector(`[data-route="${id}"]`)) continue;
    const link = el(
      "a",
      { class: "nav-link", href: "#/" + id, "data-route": id },
      icon(item[1]),
      el("span", {}, item[0]),
      id === "search" ? el("kbd", { "aria-hidden": "true" }, "Ctrl K") : null,
    );
    link.addEventListener("click", (event) => {
      event.preventDefault();
      navigate(id);
    });
    nav.append(link);
  }
  for (const link of nav.children) {
    if (link.dataset.route === active)
      link.setAttribute("aria-current", "page");
    else link.removeAttribute("aria-current");
  }
}

function art(url, className, label = "", lazy = true) {
  if (!url) return null;
  const img = el("img", {
    src: url,
    class: className,
    alt: label,
    loading: lazy ? "lazy" : "eager",
    decoding: "async",
    referrerpolicy: "no-referrer",
  });
  img.addEventListener("error", () => img.remove(), { once: true });
  return img;
}

function rememberTitle(item) {
  artwork.set(item.id, item);
  return item;
}

let pendingHomePlay=null,homeLoading=null;
function dismissHomeLoading(){if(homeLoading){homeLoading.remove();homeLoading=null;}}
function showHomeLoading(item){
 dismissHomeLoading();
 const wrap=el("div",{class:"play-loading-cover",role:"status","aria-live":"polite"},el("div",{class:"play-loading-inner"},el("span",{class:"loading-ring","aria-hidden":"true"}),el("p",{},"Opening…"),el("button",{class:"text-action",click:()=>{pendingHomePlay=null;dismissHomeLoading();}},"Cancel")));
 document.body.append(wrap);homeLoading=wrap;
}
function resumeFromHome(r){
  pendingHomePlay={id:r.item.id,episode:r.episode||""};
  if(android)showHomeLoading(r.item);
  openDetail(r.item,r.episode||"");
  if(lastRoute===currentRoute() && lastRoute.startsWith("detail/")){lastRoute="";renderPage();}
}
async function openDetail(item, episode = "") {
  if(android && /^tmdb:\d+$/.test(item.id)){
    const original=item,route=currentRoute();
    if(MoonCatCatalog.upcoming(item)){pendingHomePlay=null;showMetadataPreview(item);return;}
    message("Opening "+item.name+"…");
    try{item=await MoonCatLive.resolve(item);}catch{item=null;}
    if(route!==currentRoute()){if(pendingHomePlay?.id===original.id)pendingHomePlay=null;return;}
    if(!item){pendingHomePlay=null;showMetadataPreview(original);return;}
    if(pendingHomePlay?.id===original.id)pendingHomePlay.id=item.id;
  }
  rememberTitle(item);
  navigate(
    `detail/${item.type}/${item.id}${episode ? "/" + encodeURIComponent(episode) : ""}`,
  );
}

function showMetadataPreview(item){
  const upcoming=MoonCatCatalog.upcoming(item);
  const sheet=el("dialog",{class:"source-sheet metadata-preview","aria-label":item.name},
    el("div",{class:"sheet-bar"},el("strong",{},upcoming?"Upcoming release":"Title information"),button("Close",()=>sheet.close())),
    el("div",{class:"preview-identity"},art(item.poster,"preview-poster"),el("div",{},el("h2",{},item.name),el("p",{class:"muted"},[item.year,item.originalLanguage==="hi"?"Hindi":"English",item.type==="series"?"Series":"Movie"].filter(Boolean).join(" · ")))),
    el("p",{class:"preview-date"},upcoming?"Scheduled: "+item.released:"Playback metadata is not available for this title yet."),
    el("p",{class:"muted"},item.description||"No synopsis available."));
  document.body.append(sheet);sourceSheet=sheet;sheet.addEventListener("close",()=>{if(sourceSheet===sheet)sourceSheet=undefined;sheet.remove();},{once:true});sheet.showModal();
}
function posterCard(item, resume) {
  const image = el("span",{class:"card-image"},el("span",{},item.name));
  const img=art(item.poster);if(img){image.append(img);img.addEventListener("error",()=>{const fallback=MoonCat.safeUrl(item.background);if(fallback&&fallback!==item.poster){const next=art(fallback);if(next)image.append(next);}}, {once:true});}
  if (resume?.duration > 0)
    image.append(
      el("progress", {
        class: "progress",
        value: resume.position,
        max: resume.duration,
        "aria-label": "Playback progress",
      }),
    );
  let longPress=false;
  const card=el(
    "button",
    {
      class: "card",
      type: "button",
      "aria-label": item.name,
      click: () => {if(longPress){longPress=false;return;}openDetail(item,resume?.episode);},
    },
    image,
    el("span", { class: "card-name" }, item.name),
    el(
      "span",
      { class: "card-note" },
      resume?.label ||
        item.year ||
        (item.type === "series" ? "Series" : "Movie"),
    ),
  );
  if(android){
    let timer=0,x=0,y=0;
    const cancel=()=>clearTimeout(timer);
    const quick=()=>{longPress=true;const sheet=el("dialog",{class:"source-sheet","aria-label":"Quick actions"},el("div",{class:"sheet-bar"},el("strong",{},item.name),button("Close",()=>sheet.close())),button(settings.list[item.id]?"Remove from watchlist":"Add to watchlist",()=>{addToList(item,el("button"));sheet.close();}),button("Title details",()=>{sheet.close();openDetail(item);}));
    document.body.append(sheet);sourceSheet=sheet;sheet.addEventListener("close",()=>{longPress=false;if(sourceSheet===sheet)sourceSheet=undefined;sheet.remove();},{once:true});sheet.showModal();};
    card.addEventListener("pointerdown",e=>{longPress=false;x=e.clientX;y=e.clientY;cancel();timer=setTimeout(quick,550);});
    card.addEventListener("pointermove",e=>{if(Math.abs(e.clientX-x)>10||Math.abs(e.clientY-y)>10)cancel();});
    for(const event of ["pointerup","pointercancel","pointerleave"])card.addEventListener(event,cancel);
    card.addEventListener("contextmenu",e=>{e.preventDefault();cancel();if(!longPress)quick();});
  }
  return card;
}

function logoCard(item, label, click, news = false) {
  if(android&&!news)return el("button",{class:"collection-card",type:"button",click,"aria-label":item.name},el("span",{class:"collection-mark"},item.name),el("span",{class:"collection-card-note"},label),icon(uiGlyphs.next));
  return el(
    "button",
    { class: "card logo-card" + (news ? " news" : ""), type: "button", click },
    el("span", { class: "card-image" }, item.name, art(item.logo)),
    el("span", { class: "card-name" }, item.name),
    el("span", { class: "card-note" }, label),
  );
}

function rail(name, cards) {
  if (!cards.length) return null;
  const row = el("div", { class: "rail" }, cards);
  const scroll = (sign) =>
    row.scrollBy({
      left: sign * Math.max(150, row.clientWidth * 0.7),
      behavior: matchMedia("(prefers-reduced-motion: reduce)").matches
        ? "instant"
        : "smooth",
    });
  return el(
    "section",
    {},
    el(
      "header",
      { class: "section-head" },
      el("h2", {}, name),
      el(
        "div",
        { class: "row-controls" },
        el(
          "button",
          {
            type: "button",
            "aria-label": "Scroll " + name + " left",
            click: () => scroll(-1),
          },
          "‹",
        ),
        el(
          "button",
          {
            type: "button",
            "aria-label": "Scroll " + name + " right",
            click: () => scroll(1),
          },
          "›",
        ),
      ),
    ),
    row,
  );
}

function hero(item, actions, detail = false) {
  const info = [
    item.type === "series" ? "Series" : "Movie",
    item.year,
    ...item.genres.slice(0, 2),
  ]
    .filter(Boolean)
    .join(" · ");
  return el(
    "section",
    { class: "hero" },
    art(android && !detail ? item.poster || item.background : item.background || item.poster, "hero-media", "", false),
    el(
      "div",
      { class: "hero-copy" },
      el("p", { class: "metadata" }, info),
      el("h1", { class: detail ? "" : "hero-title" }, item.name),
      !android && item.description && el("p", {}, item.description),
      el("div", { class: "actions" }, actions),
    ),
  );
}

async function getStudio(id) {
  if (!catalogues.studios.some((item) => item.id === id))
    throw new Error("Studio unavailable.");
  if (!studioData.has(id)) {
    const result = fetch(`studios/${id}.json`)
      .then((response) => {
        if (!response.ok) throw new Error("Studio catalogue unavailable.");
        return response.json();
      })
      .then((items) => items.map(MoonCat.title))
      .catch((error) => {
        studioData.delete(id);
        throw error;
      });
    studioData.set(id, result);
  }
  return studioData.get(id);
}

function renderContinue() {
  return rail(
    "Continue watching",
    Object.values(settings.progress)
      .sort((a, b) => b.updated - a.updated)
      .slice(0, 14)
      .map((entry) => posterCard(entry.item, entry)),
  );
}

async function home(token) {
  if(android) return cinemaHome(token);
  const content = el("div", {}, status("Loading featured titles…"));
  main.append(content);
  const studioCards = rail(
    "Studios & collections",
    catalogues.studios.map((item) =>
      logoCard(item, `${item.count.toLocaleString()} titles`, () =>
        navigate("studio/" + item.id),
      ),
    ),
  );
  if (studioCards) main.append(studioCards);
  if (android) main.append(el("div", {class: "browse-more"}, button("All collections ›", () => navigate("studios"))));
  const requests = ["movie", "series"].map((type) =>
    MoonCat.providerJson(
      MoonCat.pathFor(MoonCat.cinemeta, "catalog", type, "top"),
    ).then(MoonCat.titles),
  );
  const fallback = getStudio("marvel").catch(() => []);
  if (android) {
    const local = await fallback;
    if (token !== version) return;
    const lead = local[0];
    if (lead) content.replaceChildren(hero(lead, [button("View title", () => openDetail(lead), true)]));
  }
  const [movies, series, sampleResult] = await Promise.allSettled([...requests, fallback]);
  if (token !== version) return;
  const filmList = movies.value || [];
  const seriesList = series.value || [];
  const sample = sampleResult.value || [];
  const featured =
    filmList.find((item) => item.background) ||
    filmList[0] ||
    seriesList[0] ||
    sample[0];
  content.replaceChildren();
  if (featured) {
    const saved = button(settings.list[featured.id] ? "✓ In My List" : "+ My List",
      () => addToList(featured, saved));
    content.append(hero(featured, [
      button(android ? "View title" : "View details", () => openDetail(featured), true),
      android ? saved : null,
    ]));
  }
  const playing = renderContinue();
  if (playing) content.append(playing);
  for (const [name, items] of [
    ["Popular movies", filmList],
    ["Popular series", seriesList],
    [
      "From the collections",
      !filmList.length && !seriesList.length ? sample : [],
    ],
  ]) {
    const row = rail(
      name,
      items.slice(0, 18).map((item) => posterCard(item)),
    );
    if (row) content.append(row);
  }
  if (!featured)
    content.append(
      status(
        "The online catalogue is unavailable. Browse Studios to keep exploring.",
        true,
      ),
    );
}

function studios() {
  main.append(heading("Studios & collections"));
  main.append(
    el(
      "div",
      { class: "grid wide" },
      catalogues.studios.map((item) =>
        logoCard(item, `${item.count.toLocaleString()} titles`, () =>
          navigate("studio/" + item.id),
        ),
      ),
    ),
  );
}

function filterButtons(options, selected, action) {
  return el(
    "div",
    { class: "filters", "aria-label": "Filters" },
    options.map((option) =>
      el(
        "button",
        {
          class: "chip",
          "aria-pressed": option === selected ? "true" : "false",
          type: "button",
          click: () => action(option),
        },
        option,
      ),
    ),
  );
}

const pageCleanups=new Set();
function registerPageCleanup(fn){pageCleanups.add(fn);}
function cleanupPages(){for(const fn of pageCleanups)fn();pageCleanups.clear();}
function paginated(items,target){
  target._stopPages?.();
  const grid=el("div",{class:"grid"}),sentinel=el("div",{class:"page-sentinel","aria-hidden":"true"});
  let offset=0,stopped=false;
  function append(){if(stopped||!sentinel.isConnected)return;const cards=items.slice(offset,offset+48).map(item=>posterCard(item));grid.append(...cards);offset+=cards.length;if(offset>=items.length)stop();}
  const observer=new IntersectionObserver(entries=>{if(entries.some(e=>e.isIntersecting)){append();if(offset<items.length){observer.unobserve(sentinel);observer.observe(sentinel);}}},{rootMargin:"0px 0px 600px 0px"});
  function stop(){stopped=true;observer.disconnect();pageCleanups.delete(stop);}
  target._stopPages=stop;
  target.replaceChildren(items.length?grid:status("No titles match these filters."),sentinel);
  if(items.length){append();if(!stopped){registerPageCleanup(stop);observer.observe(sentinel);}}
}

async function studio(id, token) {
  const active = catalogues.studios.find((item) => item.id === id);
  if (!active) throw new Error("Studio unavailable.");
  if(android)main.append(el("header",{class:"collection-heading"},el("button",{class:"compact-back","aria-label":"All studios",click:()=>navigate("studios")},icon(uiGlyphs.back)),el("div",{},el("p",{class:"collection-eyebrow"},"COLLECTION"),el("h1",{},active.name))));
  else main.append(heading(active.name),button("‹ All studios",()=>navigate("studios")));
  const filters = el("div", { class: android?"collection-filters":"episodes" });
  const results = el("div", { class: android?"collection-results":"episodes" }, status("Loading titles…"));
  main.append(filters, results);
  const items = await getStudio(id);
  if (token !== version) return;
  const input = el("input", {
    type: "search",
    placeholder: "Search "+active.name,
    "aria-label": "Filter titles",
  });
  const row = el("div");
  filters.append(el("div", { class: android?"collection-search":"field" },android?icon(uiGlyphs.search):null,input), row);
  let selected = "All";
  function update() {
    row.replaceChildren(
      filterButtons(["All", "Movies", "Series"], selected, (value) => {
        selected = value;
        update();
        row.querySelector('[aria-pressed="true"]').focus();
      }),
    );
    const query = input.value.trim().toLowerCase();
    paginated(
      items.filter(
        (item) =>
          (!query || item.name.toLowerCase().includes(query)) &&
          (selected === "All" ||
            (selected === "Series") === (item.type === "series")),
      ),
      results,
    );
  }
  input.addEventListener("input", () => {
    const query = input.value.trim().toLowerCase();
    paginated(
      items.filter(
        (item) =>
          item.name.toLowerCase().includes(query) &&
          (selected === "All" ||
            (selected === "Series") === (item.type === "series")),
      ),
      results,
    );
  });
  update();
}

window.__mooncatVoiceSearch=value=>{if(typeof value==="string"&&value.trim()){const q=value.trim().slice(0,120);const field=document.querySelector("#search-query");if(field){field.value=q;field.dispatchEvent(new Event("input"));}else navigate("search/"+encodeURIComponent(q));}};
async function search(token, initial) {
  const field = el("input", {
    id: "search-query",
    type: "search",
    placeholder: "Search movies and series",
    "aria-label": "Search movies and series",
    maxlength: 120,
    autocomplete: "off",
  });
  const results = el("div");
  const form = el(
    "form",
    { class: "search-form" },
    field,
    el("button", { class: "button primary", type: "submit", "aria-label":"Search" }, icon(uiGlyphs.search)),
  );
  if(android?.voiceSearch)form.append(el("button",{class:"voice-search","type":"button","aria-label":"Voice search",click:()=>android.voiceSearch()},icon("M9 5a3 3 0 0 1 6 0v7a3 3 0 0 1-6 0zM5 11v1a7 7 0 0 0 14 0v-1M12 19v3M9 22h6")));
  let foundItems=[];
  const filters=el("div",{class:"search-filters"});
  const kind=el("select",{"aria-label":"Content type"},el("option",{value:""},"All types"),el("option",{value:"movie"},"Movies"),el("option",{value:"series"},"Series"));
  const genre=el("select",{"aria-label":"Genre"},el("option",{value:""},"Any genre"),...["Action","Comedy","Drama","Thriller","Crime","Horror","Romance","Animation","Sci-Fi"].map(x=>el("option",{value:x},x)));
  const year=el("select",{"aria-label":"Release year"},el("option",{value:""},"Any year"),...Array.from({length:12},(_,i)=>String(new Date().getFullYear()-i)).map(x=>el("option",{value:x},x)));
  const rating=el("select",{"aria-label":"Minimum IMDb rating"},el("option",{value:""},"Any rating"),...["6","7","8","9"].map(x=>el("option",{value:x},x+"+ IMDb")));
  function renderResults(){const rows=foundItems.filter(x=>(!kind.value||x.type===kind.value)&&(!genre.value||x.genres?.includes(genre.value))&&(!year.value||String(x.year).startsWith(year.value))&&(!rating.value||Number(x.imdbRating)>=Number(rating.value)));paginated(rows,results);}
  for(const f of [kind,genre,year,rating]){filters.append(f);f.addEventListener("change",renderResults);}
  let request = 0;
  async function find() {
    const query = field.value.trim();
    const id = ++request;
    document.querySelector(".recent-searches")?.remove();
    if (query.length < 2) {
      results.replaceChildren(status("Enter at least two characters."));
      return;
    }
    if(android){settings.searchHistory=[query,...settings.searchHistory.filter(x=>x.toLowerCase()!==query.toLowerCase())].slice(0,12);persist();}
    history.replaceState(null, "", "#/search/" + encodeURIComponent(query));
    lastRoute = currentRoute();
    results.replaceChildren(status("Searching movies and series…"));
    if(android){
      const snap=await snapshotV6();if(token!==version||id!==request)return;
      const q=query.toLocaleLowerCase();
      const hits=MoonCatCatalog.unique([...Object.values(snap.catalogs||{}),...Object.values(snap.languages||{})].flat().map(MoonCat.title)).filter(x=>MoonCatPersonal.match(x,q)>0).sort((a,b)=>MoonCatPersonal.match(b,q)-MoonCatPersonal.match(a,q)).slice(0,36);
      if(hits.length){foundItems=hits;renderResults();}
    }
    const remote = ["movie", "series"].map((type) =>
      MoonCat.providerJson(
        `${MoonCat.cinemeta}/catalog/${type}/top/search=${encodeURIComponent(query)}.json`,
      ).then(MoonCat.titles),
    );
    const [movies, series, ...local] = await Promise.allSettled([
      ...remote,
      ...(!android?catalogues.studios.map((item) => getStudio(item.id)):[]),
    ]);
    if (token !== version || id !== request) return;
    const found = new Map();
    if(android){const snapshot=await snapshotV6();if(token!==version||id!==request)return;for(const item of MoonCatCatalog.unique([...Object.values(snapshot.catalogs||{}),...Object.values(snapshot.languages||{})].flat().map(MoonCat.title)).filter(x=>MoonCatPersonal.match(x,query)>0).slice(0,36))found.set(item.id,item);}
    for (const item of [
      ...(movies.value || []),
      ...(series.value || []),
      ...local
        .flatMap((item) => item.value || [])
        .filter((item) => item.name.toLowerCase().includes(query.toLowerCase()))
        .slice(0, 80),
    ]) {
      if (!found.has(item.id)) found.set(item.id, item);
    }
    foundItems=[...found.values()];if(android)foundItems.sort((a,b)=>MoonCatPersonal.match(b,query)-MoonCatPersonal.match(a,query));renderResults();
    if (
      !found.size &&
      movies.status === "rejected" &&
      series.status === "rejected"
    ) {
      results.replaceChildren(
        status(
          "The online search is unavailable. No matches in the included collections.",
          true,
        ),
      );
    }
  }
  let searchTimer;
  if(android) field.addEventListener("input",()=>{clearTimeout(searchTimer);request++;if(field.value.trim().length<2){results.replaceChildren();return;}searchTimer=setTimeout(()=>{if(token===version)find();},400);});
  form.addEventListener("submit", (event) => {
    event.preventDefault();
    clearTimeout(searchTimer);
    find();
  });
  main.append(heading("Search"), form);if(android)main.append(filters);
  if(android&&!initial&&settings.searchHistory.length){
    const recent=el("section",{class:"recent-searches"},el("header",{class:"section-head"},el("h2",{},"Recent searches"),button("Clear",()=>{settings.searchHistory=[];persist();recent.remove();})),el("div",{class:"recent-chips"},settings.searchHistory.map(q=>el("button",{class:"chip",click:()=>{field.value=q;find();recent.remove();}},q))));main.append(recent);
  }
  main.append(results);
  field.value = initial;
  if (initial) await find();
  else if(android){
    const snap=await snapshotV6();if(token!==version||field.value.trim())return;
    const suggested=MoonCatCatalog.unique([...(snap.catalogs?.["movie-popular"]||[]),...(snap.catalogs?.["series-popular"]||[])].map(MoonCat.title)).slice(0,18);
    if(suggested.length)results.replaceChildren(el("header",{class:"section-head"},el("h2",{},"Popular titles")),el("div",{class:"grid"},suggested.map(mobilePoster)));
  } else field.focus({ preventScroll: true });
}

function news() {
  const channels = catalogues.channels.filter((item) =>
    ["Hindi", "English"].includes(item.language),
  );
  main.append(heading("Live news"));
  const filters = el("div");
  const grid = el("div", { class: "grid wide episodes" });
  main.append(filters, grid);
  function select(language, focus = false) {
    filters.replaceChildren(
      filterButtons(["All", "Hindi", "English"], language, (value) =>
        select(value, true),
      ),
    );
    if (focus) filters.querySelector('[aria-pressed="true"]').focus();
    grid.replaceChildren(
      ...channels
        .filter(
          (channel) => language === "All" || channel.language === language,
        )
        .map((channel) =>
          logoCard(
            channel,
            `${channel.language} · Live`,
            () =>
              play(
                { item: { name: channel.name }, live: true, label: "Live" },
                [
                  {
                    ...channel,
                    provider: channel.name,
                    hls: true,
                    mime: "application/x-mpegURL",
                  },
                ],
              ),
            true,
          ),
        ),
    );
  }
  select("All");
}

function library() {
  if(android) return mobileLibrary();
  const watching = renderContinue();
  main.append(heading("My List"));
  if (watching) main.append(watching);
  const all = Object.values(settings.list);
  main.append(
    el(
      "section",
      {},
      el("header", { class: "section-head" }, el("h2", {}, "Saved titles")),
      all.length
        ? el(
            "div",
            { class: "grid" },
            all.map((item) => posterCard(item)),
          )
        : status("Save movies and series from their detail pages."),
    ),
  );
}

function storedTitle(item) {
  const { videos, ...display } = item;
  return { ...display, videos: [] };
}

function addToList(item, control) {
  if (settings.list[item.id]) {
    delete settings.list[item.id];
    message("Removed from My List.");
  } else {
    settings.list[item.id] = storedTitle(item);
    message("Saved to My List.");
  }
  control.textContent = settings.list[item.id] ? "✓ In My List" : "+ My List";
  control.setAttribute(
    "aria-pressed",
    settings.list[item.id] ? "true" : "false",
  );
  if (guestLibrary) MoonCatAccount.setSaved(item, Boolean(settings.list[item.id]));
  persist();
}

window.__mooncatTvFeedback = (result) => {
  message(result);
  refreshTvPanel?.();
};

function playOnTv(media, position = 0) {
  if (!android?.hasTv?.()) {
    android?.scanTv?.();
    return;
  }
  android.sendTv(JSON.stringify({
    contentId: media.item.id, videoId: media.videoId, type: media.item.type, title: media.item.name,
    season: media.season ?? null, episode: media.episodeNo ?? null, episodeTitle: media.episodeTitle ?? null,
    positionMs: Math.round(position * 1000),
  }));
  message("Connecting to your TV…");
}

function tvButton(media) {
  return button("Play on TV", () => playOnTv(media, settings.progress[media.videoId]?.position));
}

function tvPanel() {
  const panel = el("section", { class: "stack connection-card" });
  function update() {
    const paired = android.hasTv?.();
    panel.replaceChildren(
      el("div", {class: "connection-title"}, icon(tvGlyph), el("h2", {}, "MoonCat TV")),
      el("p", {class: "muted"}, paired ? "Paired · Keep MoonCat open on your TV." :
        "On the TV, open Settings → Phone pairing. Keep both devices on the same Wi-Fi."),
      el("div", {class: "actions"}, button(paired ? "Pair another TV" : "Scan TV QR", () => android.scanTv(), true),
        paired ? button("Forget TV", () => android.forgetTv()) : null),
    );
  }
  refreshTvPanel = update;
  update();
  return panel;
}

function preferencePanel(){
 const section=el("section",{class:"preference-panel"});
 function group(title,description,body){return el("details",{class:"pref-group"},el("summary",{},el("span",{},el("strong",{},title),el("small",{},description)),icon(uiGlyphs.next)),body);}
 const rec=el("input",{type:"checkbox"});rec.checked=settings.preferences.recommendations!==false;rec.addEventListener("change",()=>{settings.preferences.recommendations=rec.checked;persist();});
 const order=el("select",{},...["default","movies","series","hindi"].map((x,i)=>el("option",{value:x},["Balanced","Movies first","Series first","Hindi first"][i])));order.value=settings.preferences.homeOrder||"default";order.addEventListener("change",()=>{settings.preferences.homeOrder=order.value;persist();});
 const area=el("textarea",{rows:5,placeholder:"Paste a MoonCat backup here","aria-label":"Settings backup"}),note=el("p",{class:"muted",role:"status"});
 const exportBtn=button("Create backup",()=>{area.value=JSON.stringify({version:1,preferred:settings.preferred,preferences:settings.preferences,list:settings.list,progress:settings.progress,history:settings.history,searchHistory:settings.searchHistory});note.textContent="Copy and store privately. Provider credentials excluded.";});
 const restoreBtn=button("Restore backup",()=>{try{
   if(area.value.length>2000000)throw Error();const x=JSON.parse(area.value);if(x.version!==1||!["en","hi"].includes(x.preferred)||!x.list||!x.progress||!x.history)throw Error();
   if(!confirm("Replace your local library and preferences?"))return;
   for(const key of ["list","progress","history"]){settings[key]=Object.fromEntries(Object.entries(x[key]).filter(([k,v])=>/^tt\d+(?::\d+:\d+)?$/.test(k)&&v&&/^tt\d+$/.test((key==="list"?v:v.item)?.id||"")).slice(0,200));}
   settings.preferred=x.preferred;settings.preferences={recommendations:x.preferences?.recommendations!==false,homeOrder:["default","movies","series","hindi"].includes(x.preferences?.homeOrder)?x.preferences.homeOrder:"default"};settings.searchHistory=Array.isArray(x.searchHistory)?x.searchHistory.filter(v=>typeof v==="string").slice(0,12):[];persist();note.textContent="Local backup restored.";
 }catch{note.textContent="Invalid backup."; }});
 section.append(group("Home & recommendations","Personalize your catalogue",el("div",{class:"pref-content"},el("label",{class:"pref-toggle"},el("span",{},"Recommended for you"),rec),el("label",{class:"field"},"Home order",order))),
 group("Backup & restore","Local library and preferences",el("div",{class:"pref-content"},area,el("div",{class:"actions"},exportBtn,restoreBtn),note)),
 group("Storage & diagnostics","Refresh cached data",el("div",{class:"pref-content"},button("Clear catalogue cache",()=>{for(const k of Object.keys(localStorage))if(k.startsWith("mooncat-live12:"))localStorage.removeItem(k);MoonCat.clearCache();MoonCatLive.clearCache();cinemaLive.clear();sourceRequests.clear();message("Saved catalogue cache cleared. Watch history retained.");}),el("p",{class:"muted"},"MoonCat Mobile · playback preview · Android player · "+settings.addons.length+" configured providers"))));
 return section;
}

function renderSettings() {
  main.append(heading("Settings"));
  if (android) main.append(preferencePanel(),tvPanel());
  const accountPanel = typeof MoonCatAccount !== "undefined" && MoonCatAccount.render();
  if (accountPanel) main.append(accountPanel);
  const label = el(
    "label",
    { class: "field", for: "language" },
    "Preferred audio",
  );
  const select = el(
    "select",
    { id: "language" },
    el("option", { value: "hi" }, "Hindi"),
    el("option", { value: "en" }, "English"),
  );
  select.value = settings.preferred;
  select.addEventListener("change", () => {
    settings.preferred = select.value;
    persist();
  });
  label.append(select);

  const saved = el("div", { class: "stack" });
  function showAddons() {
    saved.replaceChildren(
      ...settings.addons.map((addon) =>
        el(
          "div",
          { class: "line-item plain" },
          el("strong", {}, addon.name),
          button("Remove", () => {
            settings.addons = settings.addons.filter(
              (item) => item.url !== addon.url,
            );
            sourceRequests.clear();
            persist();
            showAddons();
          }),
        ),
      ),
    );
  }
  showAddons();

  const field = el("input", {
    id: "addon",
    type: "url",
    required: true,
    autocomplete: "off",
    spellcheck: "false",
    placeholder: "https://provider.example/manifest.json",
  });
  const submit = el(
    "button",
    { type: "submit", class: "button primary" },
    "Add provider",
  );
  const outcome = el("p", { role: "status", class: "muted" });
  const form = el(
    "form",
    { class: "settings-form" },
    el(
      "label",
      { class: "field", for: "addon" },
      "Stremio-compatible manifest URL",
      field,
    ),
    el("div", { class: "actions" }, submit),
    outcome,
  );
  form.addEventListener("submit", async (event) => {
    event.preventDefault();
    const url = MoonCat.safeUrl(
      field.value.trim().replace(/^stremio:/i, "https:"),
    );
    if (
      !url ||
      !new URL(url).pathname.endsWith("/manifest.json") ||
      new URL(url).search ||
      new URL(url).hash
    ) {
      outcome.textContent = "Enter an HTTPS address ending in /manifest.json.";
      return;
    }
    submit.disabled = true;
    outcome.textContent = "Checking provider…";
    try {
      const manifest = await MoonCat.providerJson(url);
      const resource =
        Array.isArray(manifest.resources) &&
        manifest.resources.find(
          (value) => value === "stream" || value?.name === "stream",
        );
      if (!resource)
        throw new Error(
          "This provider does not advertise movie or series streams.",
        );
      const name = String(manifest.name || "Stream provider").slice(0, 100);
      if (settings.addons.some((item) => item.url === url))
        throw new Error("This provider is already installed.");
      if (settings.addons.length >= 12)
        throw new Error("Remove a provider before adding another.");
      settings.addons.push({
        name,
        url,
        types:
          (resource?.types || manifest.types || []).filter?.(
            (type) => type === "movie" || type === "series",
          ) || [],
      });
      sourceRequests.clear();
      persist();
      field.value = "";
      outcome.textContent = name + " added.";
      showAddons();
    } catch (error) {
      outcome.textContent = error.message;
    } finally {
      submit.disabled = false;
    }
  });
  main.append(
    el(
      "section",
      { class: "stack" },
      label,
      el("h2", {}, "Playback providers"),
      el(
        "p",
        { class: "muted" },
        android ? "Add a Stremio-compatible provider for direct video or torrent sources." : "Add a provider that returns direct HTTPS streams.",
      ),
      saved,
      form,
    ),
  );
}

async function detail(type, id, episodeId, token) {
  if (!/^tt\d+$/.test(id) || !["movie", "series"].includes(type))
    throw new Error("Title unavailable.");
  const saved = artwork.get(id) || settings.list[id];
  main.append(status("Loading title…"));
  const item = (await MoonCat.providerJson(
    MoonCat.pathFor(MoonCat.cinemeta, "meta", type, id),
  )
    .then((value) =>
      value.meta ? MoonCat.title({ ...value.meta, id, type }) : null,
    )
    .catch(() => null)) ||
    saved || { id, type, name: id, genres: [], videos: [] };
  if (token !== version) return;
  if(android && !item.released && saved?.released) item.released=saved.released;
  rememberTitle(item);
  const list = button(settings.list[id] ? "✓ In My List" : "+ My List", () =>
    addToList(item, list),
  );
  list.setAttribute("aria-pressed", settings.list[id] ? "true" : "false");
  const actions = [list];
  const future = android && MoonCatCatalog.upcoming(item);
  const sources = el("section", { class: "stack episodes" });
  const sheet = android ? el("dialog", {class:"source-sheet", "aria-label":"Playback sources"},
    el("div", {class:"sheet-bar"}, el("span", {"aria-hidden":"true"}, "Sources"), button("Close", () => sheet.close())),
    sources) : null;
  if (sheet) {
    sourceSheet = sheet;
    sheet.addEventListener("close", () => { if (!sheet.open) { sources.selection = null; sources.stopLookup?.(); } });
  }
  const directMedia = { item, videoId: id, label: "" };
  let tvMedia = !future && type === "movie" ? directMedia : null;
  if (future) {
    actions.unshift(el("p", {class:"release-note"}, "Coming "+MoonCatCatalog.dateKey(item)));
  } else if (type === "movie") {
    actions.unshift(
      button(
        settings.progress[id] ? "Resume" : "Play",
        () => selectSources(directMedia, sources, true),
        true,
      ),
      button("Sources", () => selectSources(directMedia, sources, false)),
    );
  } else if (item.videos.length) {
    const entry =
      item.videos.find((video) => video.id === episodeId) ||
      item.videos.find((video) => settings.progress[video.id]) ||
      item.videos.find((video) => Number(video.season) > 0) ||
      item.videos[0];
    tvMedia = episodeMedia(item, entry);
    actions.unshift(
      button(
        settings.progress[entry.id]
          ? "Resume " + episodeLabel(entry)
          : "Play " + episodeLabel(entry),
        () => selectSources(episodeMedia(item, entry), sources, true),
        true,
      ),
    );
  }
  if (android && tvMedia) { actions.splice(1, 0, tvButton(tvMedia)); if (type === "series") actions.push(button("Sources",()=>selectSources(tvMedia,sources,false))); }
  const synopsis = android && item.description ? el("details", {class: "synopsis", open:true},
    el("summary", {}, "Story"), el("p", {}, item.description)) : null;
  main.replaceChildren(...[
    !android && el("div", { class: "detail-top" }, button("‹ Back", back)),
    android ? mobileDetailHero(item,actions) : hero(item, actions, true),
    synopsis,
    sheet || sources,
  ].filter(Boolean));
  main.classList.add("detail");
  if (type === "series" && !future) main.append(episodes(item, sources, episodeId));
  if(android&&item.trailers?.length){const t=item.trailers[0];main.append(el("section",{class:"trailer-row"},button("Watch trailer",()=>openExternal("https://www.youtube.com/watch?v="+encodeURIComponent(t.source)))));}
  if (android && tvMedia) sourceLookup(tvMedia);
  if(android && pendingHomePlay?.id===id){const request=pendingHomePlay;pendingHomePlay=null;dismissHomeLoading();if(!future&&tvMedia&&(!request.episode||tvMedia.videoId===request.episode))selectSources(tvMedia,sources,true);}
  if(android && nativeNextEpisode && !future){const chosen=item.videos.find(v=>v.id===nativeNextEpisode);nativeNextEpisode="";if(chosen)selectSources(episodeMedia(item,chosen),sources,true);}
}

function episodeLabel(video) {
  return `S${video.season} E${video.episode}`;
}

function episodeMedia(item, video) {
  return {
    item,
    videoId: video.id,
    label: episodeLabel(video) + ((video.name||video.title) ? ` · ${video.name||video.title}` : ""),
    episode: video.id,
    season: Number(video.season),
    episodeNo: Number(video.episode),
    episodeTitle: video.name || video.title || null,
  };
}

function episodeArtwork(item,video){
  const frame=el("span",{class:"episode-artwork","aria-hidden":"true"},el("span",{class:"episode-art-fallback"},"Episode "+video.episode));
  const primary=MoonCat.safeUrl(video.thumbnail),fallback=MoonCat.safeUrl(item.background)||MoonCat.safeUrl(item.poster);
  const attach=(url,backup)=>{const img=art(url);if(!img)return;frame.append(img);img.addEventListener("error",()=>{if(backup&&backup!==url)attach(backup,"");},{once:true});};
  if(primary)attach(primary,fallback);else if(fallback)attach(fallback,"");
  frame.append(el("span",{class:"episode-number"},"EP "+video.episode));
  return frame;
}

function episodes(item, sources, episodeId) {
  const valid = item.videos.filter(
    (video) =>
      typeof video.id === "string" &&
      Number.isFinite(Number(video.season)) &&
      Number.isFinite(Number(video.episode)),
  );
  if (!valid.length)
    return status("Episode data is unavailable for this series.", true);
  const seasons = [...new Set(valid.map((video) => Number(video.season)))].sort(
    (a, b) => (a || Infinity) - (b || Infinity),
  );
  const choose = el(
    "select",
    { id: "season", "aria-label": "Season" },
    seasons.map((season) =>
      el("option", { value: season }, season ? "Season " + season : "Specials"),
    ),
  );
  const list = el("div", { class: "stack" });
  const defaultSeason =
    valid.find((video) => video.id === episodeId)?.season ?? seasons[0];
  choose.value = String(defaultSeason);
  function show() {
    const buttons = valid
      .filter((video) => Number(video.season) === Number(choose.value))
      .sort((a, b) => Number(a.episode) - Number(b.episode))
      .map((video) => {
        const media = episodeMedia(item, video);
        return el(
          "button",
          {
            class: "line-item episode",
            type: "button",
            click: () => selectSources(media, sources, true),
          },
          episodeArtwork(item,video),
          el(
            "span",
            {},
            el("strong", {}, video.name || video.title || "Episode " + video.episode),
            el(
              "span",
              { class: "muted" },
              episodeLabel(video) +
                (settings.progress[video.id] ? " · Resume available" : ""),
            ),
          ),
        );
      });
    list.replaceChildren(...buttons);
  }
  choose.addEventListener("change", show);
  show();
  return el(
    "section",
    { class: "stack episodes" },
    el("h2", {}, "Episodes"),
    el("label", { class: "field", for: "season" }, "Season", choose),
    list,
  );
}

function sourceLookup(media) {
  const providers = settings.addons.filter(a => !a.types.length || a.types.includes(media.item.type));
  const key = JSON.stringify([media.item.type, media.videoId, providers.map(p=>p.url)]);
  const cached = sourceRequests.get(key);
  if (cached && cached.expires > Date.now()) return cached;
  const listeners = new Set();
  const state = {items:[], done:false, expires:Date.now()+120000, listeners, key};
  const run = MoonCatDiscovery.discover(providers.map(provider=>async()=>{
    const result = await MoonCat.providerJson(MoonCat.pathFor(provider.url.slice(0,-"/manifest.json".length),"stream",media.item.type,media.videoId));
    return Array.isArray(result.streams) ? result.streams.filter(x=>x && typeof x==="object").map(entry=>({entry,provider:provider.name})) : [];
  }), items => {
    state.items=items;
    for(const listener of listeners) listener();
  });
  state.promise=run.done.then(items=>{
    state.items=items; state.done=true;
    if(!items.length) state.expires=Date.now()+3000;
    for(const listener of listeners) listener();
  });
  sourceRequests.set(key,state);
  if(sourceRequests.size>25) sourceRequests.delete(sourceRequests.keys().next().value);
  return state;
}

function selectSources(media,target,autoplay) {
  const token=version;
  const selection=Symbol();
  if(target.stopLookup) target.stopLookup();
  target.selection=selection;
  if(sourceSheet && target.parentNode===sourceSheet && !sourceSheet.open) sourceSheet.showModal();
  const title=el("h2",{tabindex:"-1"},media.label || "Playback sources");
  const loading=el("div",{class:"source-loading",role:"status","aria-live":"polite"},el("span",{class:"loading-ring","aria-hidden":"true"}),el("h3",{},"Finding source…"));
  target.replaceChildren(loading);
  if(sourceSheet)sourceSheet.classList.toggle("auto-loading",!!autoplay);
  const elapsed=setTimeout(()=>{loading.querySelector("h3").textContent="Still checking…";},10000);
  const state=sourceLookup(media);
  const canPlay=s=>Boolean(s.url || (android && s.torrent));
  let timer;
  let launched=false;
  const valid=()=>token===version && target.selection===selection && target.isConnected;
  const stop=()=>{clearTimeout(timer);clearTimeout(elapsed);state.listeners.delete(update);};
  target.stopLookup=stop;
  function launch(streams) {
    if(!valid() || launched || !streams.length) return;
    launched=true; stop(); play(media,MoonCat.fallbacks(streams), true);
  }
  function update(){
    if(!valid()){stop();return;}
    const streams=MoonCat.orderedSources([state.items],settings.preferred);
    const playable=streams.filter(canPlay);
    if(autoplay && playable.length){
      // A short settle window lets similarly fast responses compete without
      // holding the player until the slowest provider returns.
      if(state.done){launch(playable);return;}
      if(!timer) timer=setTimeout(()=>{
        launch(MoonCat.orderedSources([state.items],settings.preferred).filter(canPlay));
      },650);
    }
    const rows=streams.map(stream=>el("button",{class:"line-item source-option",type:"button",click:()=>{
      if(canPlay(stream)){stop();play(media,[stream,...playable.filter(s=>s!==stream)].slice(0,8));}
      else openExternal(stream.external);
    }},el("strong",{},stream.name),el("span",{class:"muted"},[stream.provider,stream.quality,stream.url?"Direct":stream.torrent?"Peer stream":"External"].filter(Boolean).join(" · "))));
    if(autoplay&&playable.length){loading.querySelector("h3").textContent="Opening playback…";return;}
    if(rows.length){
      if(sourceSheet)sourceSheet.classList.remove("auto-loading");
      target.replaceChildren(title,el("p",{class:"source-summary"},playable.length+" playable"+(state.done?"":" · still checking")), ...rows);
    }else if(state.done){
      if(sourceSheet)sourceSheet.classList.remove("auto-loading");
      target.replaceChildren(title,status("No compatible source was returned.",true),button("Retry",()=>{sourceRequests.delete(state.key);for(const provider of settings.addons)MoonCat.invalidateJson(MoonCat.pathFor(provider.url.slice(0,-"/manifest.json".length),"stream",media.item.type,media.videoId));selectSources(media,target,autoplay);},true),button("Playback settings",()=>navigate("settings")));
    }
    if(state.done) stop();
  }
  state.listeners.add(update);
  update();
}

function openExternal(url) {
  if (android) android.openExternal(url);
  else
    MoonCat.rpc("external", { url }).catch(() =>
      message("MoonCat could not open your browser."),
    );
}

function record(media, position, duration, complete = false) {
  if (!media || media.live || !media.videoId) return;
  if(Number.isFinite(position)&&Number.isFinite(duration)&&duration>0&&(position>=3||complete)){
    settings.history[media.videoId]={item:storedTitle(media.item),episode:media.episode||"",label:media.label,position,duration,completed:complete||position/duration>.97,updated:Date.now()};
    settings.history=Object.fromEntries(Object.entries(settings.history).sort((a,b)=>b[1].updated-a[1].updated).slice(0,200));
  }
  if (complete || (duration > 0 && position / duration > 0.97)) {
    delete settings.progress[media.videoId];
  } else {
    if (
      !Number.isFinite(position) ||
      !Number.isFinite(duration) ||
      position < 3 ||
      duration <= 0
    )
      return;
    settings.progress[media.videoId] = {
      item: storedTitle(media.item),
      position,
      duration,
      episode: media.episode || "",
      label: media.label,
      updated: Date.now(),
    };
  }
  const progress = Object.entries(settings.progress)
    .sort((a, b) => b[1].updated - a[1].updated)
    .slice(0, 40);
  settings.progress = Object.fromEntries(progress);
  if (guestLibrary) MoonCatAccount.record(media, position, duration, complete);
  persist();
}

let nativePlayback;
let nativeNextEpisode="";
let nativeRelated=[];
let nativeStartFull=false;
window.__mooncatNativeAction = (token, changed, saved, next, related, full) => {
  if(nativePlayback?.token!==token)return;
  const media=nativePlayback.media;
  if(changed){if(saved)settings.list[media.item.id]=storedTitle(media.item);else delete settings.list[media.item.id];if(guestLibrary)MoonCatAccount.setSaved(media.item,saved);persist();}
  if(next && media.item.type==="series" && media.item.videos.some(v=>v.id===next)){nativeNextEpisode=next;nativeStartFull=!!full;openDetail(media.item,next);}
  else if(/^(movie|series)\/tt\d+$/.test(related))navigate("detail/"+related);
  else if(changed){lastRoute="";renderPage();}
};
window.__mooncatProgress = (token, position, duration, complete) => {
  if (nativePlayback?.token === token)
    record(nativePlayback.media, position, duration, complete);
};

function play(media, streams, autoProbe = false) {
  if (sourceSheet?.open) sourceSheet.close();
  const resume = settings.progress[media.videoId]?.position || 0;
  if (android) {
    const token = String(Date.now()) + Math.random().toString(36).slice(2);
    nativePlayback = { token, media };
    const videos=(media.item.videos||[]).filter(v=>typeof v.id==="string"&&Number.isFinite(Number(v.season))&&Number.isFinite(Number(v.episode))).sort((a,b)=>(Number(a.season)||999)-(Number(b.season)||999)||Number(a.episode)-Number(b.episode));
    const selected=Math.max(0,videos.findIndex(v=>v.id===media.videoId));
    const from=Math.max(0,Math.min(selected-70,videos.length-150));
    const episodes=videos.slice(from,from+150).map(v=>({id:v.id,season:Number(v.season),episode:Number(v.episode),title:String(v.name||v.title||"Episode "+v.episode).slice(0,130),thumbnail:MoonCat.safeUrl(v.thumbnail)||"",fallback:media.item.background||media.item.poster||"",overview:String(v.overview||v.description||"").slice(0,240),released:typeof v.released==="string"?v.released.slice(0,10):""}));
    const related=MoonCatCatalog.unique(nativeRelated).filter(x=>x.id!==media.item.id&&x.type===media.item.type&&!MoonCatCatalog.upcoming(x)&&x.genres?.some(g=>media.item.genres?.includes(g))).slice(0,12).map(x=>({id:x.id,type:x.type,title:x.name,year:x.year,thumbnail:x.background||x.poster,fallback:x.poster||""}));
    const full=nativeStartFull;nativeStartFull=false;
    android.play(
      JSON.stringify({
        token,
        autoProbe,
        title: media.item.name,
        poster: media.item.poster || "",
        background: media.item.background || "",
        genres: media.item.genres||[],
        imdbRating: String(media.item.imdbRating||""),
        description: (media.item.description||"").slice(0,1800),
        year: media.item.year||"",
        saved: !!settings.list[media.item.id],
        episodes,related,fullscreen:full,
        label: media.label,
        live: !!media.live,
        streams,
        resume,
        language: settings.preferred,
        contentId: media.item.id,
        videoId: media.videoId,
        type: media.item.type,
        season: media.season ?? null,
        episode: media.episodeNo ?? null,
        episodeTitle: media.episodeTitle ?? null,
      }),
    );
    return;
  }
  // Closing playback restores the exact browse location without adding a fake page to history.
  playerCleanup?.();
  const restore = window.scrollY;
  const focus = document.activeElement;
  const video = el("video", {
    controls: true,
    playsinline: true,
    tabindex: "0",
    "aria-label": media.item.name,
  });
  const label = el("p", { class: "player-status", role: "status" });
  const close = button("‹ Back", () => playerCleanup?.());
  const fullscreen = button("Fullscreen", () => {
    if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
    else
      video.requestFullscreen?.().catch(() => {
        shell.classList.toggle("theater");
        fullscreen.textContent = shell.classList.contains("theater")
          ? "Exit theater view"
          : "Fullscreen";
      });
  });
  const fallback = button("Open in browser", () =>
    openExternal(streams[index].url),
  );
  fallback.hidden = true;
  const trackControls = el("div", { class: "actions" });
  const shell = el(
    "main",
    { class: "player-view" },
    el("div", { class: "player-top" }, close, el("h2", {}, media.item.name)),
    video,
    label,
    el("div", { class: "actions" }, fullscreen, fallback),
    trackControls,
  );
  let index = 0;
  let hls;
  let timeout;
  let serial = 0;
  let ready = false;
  let failedGeneration = -1;
  let lastPosition = resume;
  let updateTime = 0;
  let ended = false;
  const reset = () => {
    clearTimeout(timeout);
    if (hls) hls.destroy();
    hls = null;
    video.removeAttribute("src");
    video.load();
  };
  function failed(generation) {
    if (generation !== serial || failedGeneration === generation) return;
    failedGeneration = generation;
    if (index + 1 < streams.length && !ready) {
      index += 1;
      load();
      return;
    }
    clearTimeout(timeout);
    fallback.hidden = !streams[index]?.url;
    label.textContent =
      "Playback was interrupted or this format is unavailable on Windows.";
  }
  function addTrackPicker(name, options, selected, change, allowOff) {
    if (!options.length || (options.length === 1 && !allowOff)) return;
    const labels = options.map((track, i) =>
      el("option", { value: i }, track.name || track.lang || `Track ${i + 1}`),
    );
    if (allowOff) labels.unshift(el("option", { value: -1 }, "Off"));
    const select = el("select", { "aria-label": name }, labels);
    select.value = String(selected);
    select.addEventListener("change", () => change(Number(select.value)));
    trackControls.append(el("label", { class: "track-picker" }, name, select));
  }
  function showTracks(instance, selectPreferred = false) {
    if (instance !== hls) return;
    trackControls.replaceChildren();
    if (selectPreferred) {
      const preferred =
        settings.preferred === "en"
          ? /^(en|eng|english)\b/i
          : /^(hi|hin|hindi)\b/i;
      const matching = instance.audioTracks.findIndex((track) =>
        preferred.test(track.lang || track.name || ""),
      );
      if (matching >= 0) instance.audioTrack = matching;
    }
    addTrackPicker(
      "Audio",
      instance.audioTracks,
      instance.audioTrack,
      (index) => {
        instance.audioTrack = index;
      },
      false,
    );
    addTrackPicker(
      "Subtitles",
      instance.subtitleTracks,
      instance.subtitleTrack,
      (index) => {
        instance.subtitleTrack = index;
      },
      true,
    );
  }
  async function load() {
    const generation = ++serial;
    reset();
    trackControls.replaceChildren();
    ready = false;
    const stream = streams[index];
    label.textContent = `Connecting to ${stream.provider}…`;
    try {
      const result = await MoonCat.rpc("play", {
        url: stream.url,
        headers: stream.headers || {},
        hls: !!stream.hls,
      });
      if (generation !== serial) return;
      if (result.hls && window.Hls?.isSupported()) {
        const instance = new window.Hls({
          maxBufferLength: 22,
          backBufferLength: 15,
          capLevelToPlayerSize: true,
        });
        hls = instance;
        instance.on(window.Hls.Events.ERROR, (_event, data) => {
          if (data.fatal) failed(generation);
        });
        instance.on(window.Hls.Events.MANIFEST_PARSED, () => {
          const cap = instance.levels.findLastIndex(
            (level) => level.height <= 1080,
          );
          if (cap >= 0 && cap < instance.levels.length - 1)
            instance.autoLevelCapping = cap;
          showTracks(instance, true);
          video.play().catch(() => {});
        });
        instance.on(window.Hls.Events.AUDIO_TRACKS_UPDATED, () =>
          showTracks(instance, true),
        );
        instance.on(window.Hls.Events.SUBTITLE_TRACKS_UPDATED, () =>
          showTracks(instance),
        );
        instance.loadSource(result.path);
        instance.attachMedia(video);
      } else {
        video.src = result.path;
        video.play().catch(() => {});
      }
      timeout = setTimeout(() => failed(generation), 18000);
    } catch {
      failed(generation);
    }
  }
  video.addEventListener("loadedmetadata", () => {
    if (
      !media.live &&
      lastPosition > 0 &&
      Number.isFinite(video.duration) &&
      video.duration > lastPosition
    )
      video.currentTime = lastPosition;
  });
  video.addEventListener("playing", () => {
    ready = true;
    clearTimeout(timeout);
    label.textContent = `${media.label ? media.label + " · " : ""}${streams[index].provider}`;
  });
  video.addEventListener("error", () => {
    if (video.currentSrc) failed(serial);
  });
  video.addEventListener("timeupdate", () => {
    if (!video.currentTime) return;
    lastPosition = video.currentTime;
    if (Date.now() - updateTime > 10000) {
      updateTime = Date.now();
      record(media, video.currentTime, video.duration);
    }
  });
  video.addEventListener("ended", () => {
    ended = true;
    record(media, video.currentTime, video.duration, true);
  });
  function controls(event) {
    if (event.key === "Escape" && !document.fullscreenElement) {
      event.preventDefault();
      playerCleanup?.();
      return;
    }
    if (
      event.target instanceof Element &&
      event.target.closest("button,input,select,textarea")
    )
      return;
    if (
      ["ArrowLeft", "ArrowRight"].includes(event.key) &&
      !media.live &&
      Number.isFinite(video.duration)
    ) {
      event.preventDefault();
      video.currentTime = Math.max(
        0,
        Math.min(
          video.duration,
          video.currentTime + (event.key === "ArrowRight" ? 10 : -10),
        ),
      );
    }
    if (event.key.toLowerCase() === "f") fullscreen.click();
    if (event.code === "Space" && event.target !== video) {
      event.preventDefault();
      if (video.paused) video.play().catch(() => {});
      else video.pause();
    }
  }
  document.addEventListener("keydown", controls, true);
  main.hidden = true;
  main.after(shell);
  video.focus({ preventScroll: true });
  playerCleanup = () => {
    record(media, lastPosition, video.duration, ended);
    serial += 1;
    reset();
    document.removeEventListener("keydown", controls, true);
    shell.remove();
    main.hidden = false;
    window.scrollTo(0, restore);
    focus?.focus({ preventScroll: true });
    playerCleanup = null;
  };
  load();
}

function decode(value) {
  try {
    return decodeURIComponent(value || "");
  } catch {
    return "";
  }
}

async function renderPage() {
  if (!catalogues) return;
  const route = currentRoute();
  if (lastRoute === route && version) return;
  playerCleanup?.();
  cleanupPages();
  if (lastRoute) positionByRoute.set(lastRoute, window.scrollY);
  const [page, first, second, third] = route.split("/");
  const token = ++version;
  if(pendingHomePlay&&(page!=="detail"||second!==pendingHomePlay.id)){pendingHomePlay=null;dismissHomeLoading();}
  lastRoute = route;
  const tab = android && ["studio","studios","news","catalog"].includes(page) ? "discover" : page === "studio" ? "studios" : page === "detail" ? "" : page;
  if(android){
    document.body.dataset.page=page;
    document.body.classList.remove("immersive-home");
    document.querySelector(".brand span").textContent=page==="home"?"Home":"MoonCat";
  }
  renderNav(tab);
  main.replaceChildren();
  main.className = page === "home" ? "browse-home" : "";
  refreshTvPanel = undefined;
  sourceSheet = undefined;
  main.setAttribute("aria-busy", "true");
  window.scrollTo(0, 0);
  if (token > 1) main.focus({ preventScroll: true });
  try {
    if (page === "detail") await detail(first, second, decode(third), token);
    else if (page === "studio") await studio(first, token);
    else if (page === "discover" && android) await cinemaDiscover(token,first);
    else if (page === "catalog" && android) await cinemaCatalog(token,decode(first));
    else if (page === "studios") studios();
    else if (page === "search") await search(token, decode(first));
    else if (page === "news") news();
    else if (page === "library") library();
    else if (page === "settings") renderSettings();
    else await home(token);
  } catch (error) {
    if(token===version){pendingHomePlay=null;dismissHomeLoading();}
    if (token === version)
      main.replaceChildren(
        status(error.message || "MoonCat could not open this page.", true),
        button("Go home", () => navigate("home")),
      );
  } finally {
    if (token === version) {
      main.setAttribute("aria-busy", "false");
      if (page !== "search" && positionByRoute.has(route))
        window.scrollTo(0, positionByRoute.get(route));
    }
  }
}

async function start() {
  try {
    if (android) {
      document.body.classList.add("phone");
      document.querySelector(".brand img").src = "logos/mooncat-phone.webp";
      const connect = el("button", {class:"phone-action", type:"button", "aria-label":"Search", click: () => navigate("search")}, icon(uiGlyphs.search));
      const settingsButton = el("button", {class:"phone-action", type:"button", "aria-label":"Settings", click: () => navigate("settings")}, icon(uiGlyphs.person));
      document.querySelector(".chrome").append(connect, settingsButton);
    }
    const requests = [
      fetch("catalogues.json").then((response) => response.json()),
      android
        ? Promise.resolve().then(() =>
            JSON.parse(localStorage.getItem("mooncat-v3-client") || "{}"),
          )
        : MoonCat.rpc("state", {}),
    ];
    const [data, stored] = await Promise.allSettled(requests);
    if (android && stored.status === "fulfilled" && !Array.isArray(stored.value?.addons)) settings.addons = builtinProviders.slice();
    if (data.status === "rejected") throw data.reason;
    catalogues = data.value;
    if (
      stored.status === "fulfilled" &&
      stored.value &&
      typeof stored.value === "object"
    ) {
      for (const key of Object.keys(settings))
        if (
          typeof stored.value[key] === typeof settings[key] &&
          stored.value[key] !== null
        )
          settings[key] = stored.value[key];
    }
    if (android && stored.status === "fulfilled" && !localStorage.getItem("mooncat-providers-v16")) {
      // Preserve custom providers and a deliberate removal of Torrentio.
      for (const provider of builtinProviders.slice(1)) {
        if (!settings.addons.some(a => new URL(a.url).hostname === new URL(provider.url).hostname) && settings.addons.length < 12)
          settings.addons.push(provider);
      }
      persist();
      localStorage.setItem("mooncat-providers-v16", "1");
    }
    if (android && typeof MoonCatAccount !== "undefined") {
      MoonCatAccount.onSnapshot(snapshot => {
        if (snapshot) {
          guestLibrary ||= { list: settings.list, progress: settings.progress };
          Object.assign(settings, snapshot);
        } else if (guestLibrary) {
          Object.assign(settings, guestLibrary);
          guestLibrary = undefined;
        }
        if (lastRoute === "home" || lastRoute === "library") {
          lastRoute = "";
          renderPage();
        }
      });
      MoonCatAccount.start();
      window.mooncatOpenAccount = () => navigate("settings");
    }
    document
      .querySelector(".top-search")
      .addEventListener("click", () => navigate("search"));
    document.querySelector(".brand").addEventListener("click", (event) => {
      event.preventDefault();
      navigate("home");
    });
    document.querySelector(".skip").addEventListener("click", (event) => {
      event.preventDefault();
      main.focus();
    });
    window.addEventListener("hashchange", renderPage);
    window.addEventListener("keydown", (event) => {
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === "k") {
        event.preventDefault();
        if (currentRoute().startsWith("search"))
          document.querySelector("#search-query")?.focus();
        else navigate("search");
      }
      if (!playerCleanup && event.altKey && event.key === "ArrowLeft") {
        event.preventDefault();
        back();
      }
    });
    if (!location.hash.startsWith("#/"))
      history.replaceState(null, "", "#/home");
    await renderPage();
    if(android) snapshotV6().then(s=>{nativeRelated=[...Object.values(s.catalogs||{}),...Object.values(s.languages||{})].flat().map(MoonCat.title);}).catch(()=>{});
  } catch {
    main.replaceChildren(
      status("MoonCat could not load its packaged catalogues.", true),
    );
    main.setAttribute("aria-busy", "false");
  }
}

start();
