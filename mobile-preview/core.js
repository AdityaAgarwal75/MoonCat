"use strict";

const MoonCat = (() => {
  const cinemeta = "https://v3-cinemeta.strem.io";
  const calls = new Map();
  const pending = new Map();
  let callId = 0;
  const safeHeader =
    /^(accept|authorization|origin|referer|user-agent|x-[a-z0-9-]+)$/i;

  window.__mooncatResult = (id, payload, error) => {
    const callback = pending.get(id);
    if (!callback) return;
    pending.delete(id);
    clearTimeout(callback.timer);
    if (error) callback.reject(new Error(error));
    else callback.resolve(payload);
  };

  function nativeRequest(url) {
    return new Promise((resolve, reject) => {
      const id = ++callId;
      const timer = setTimeout(() => {
        pending.delete(id);
        reject(new Error("The provider timed out."));
      }, 18000);
      pending.set(id, { resolve, reject, timer });
      window.MoonCatAndroid.request(id, url);
    });
  }

  function safeUrl(value) {
    if (typeof value !== "string" || value.length > 8192) return "";
    try {
      const url = new URL(value);
      if (url.protocol !== "https:" || url.username || url.password) return "";
      return url.href;
    } catch {
      return "";
    }
  }

  function poster(id, asset = "poster") {
    return /^tt\d+$/.test(id)
      ? `https://images.metahub.space/${asset}/medium/${id}/img`
      : "";
  }

  async function rpc(path, data) {
    const response = await fetch(`api/${path}`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(data),
      cache: "no-store",
    });
    if (!response.ok)
      throw new Error((await response.text()).trim() || "The request failed.");
    return response.json();
  }

  function providerJson(url, ttl = 120000) {
    const key = safeUrl(url);
    if (!key) return Promise.reject(new Error("Use a valid HTTPS URL."));
    const cached = calls.get(key);
    if (cached && cached.until > Date.now()) return cached.promise;
    const promise = (
      window.MoonCatAndroid ? nativeRequest(key) : rpc("json", { url: key })
    ).catch((error) => {
      calls.delete(key);
      throw error;
    });
    if (calls.size >= 120) calls.delete(calls.keys().next().value);
    calls.set(key, { until: Date.now() + ttl, promise });
    return promise;
  }

  function title(item) {
    const id = item.id || item.imdb || item.imdb_id || "";
    const type = item.type === "series" ? "series" : "movie";
    return {
      id,
      type,
      name: item.name || item.title || "Untitled",
      poster: safeUrl(item.poster) || poster(id),
      background: safeUrl(item.background) || poster(id, "background"),
      year:
        item.releaseInfo || (/^\d{4}$/.test(item.year || "") ? item.year : ""),
      description: item.description || "",
      released: typeof item.released === "string" ? item.released : "",
      imdbRating: item.imdbRating || "",
      runtime: item.runtime || "",
      trailers: Array.isArray(item.trailers)?item.trailers.filter(t=>t&&/^[A-Za-z0-9_-]{11}$/.test(t.source||"")).slice(0,3):[],
      cast: Array.isArray(item.cast)?item.cast.slice(0,12):[],
      director: Array.isArray(item.director)?item.director.slice(0,5):typeof item.director==="string"?[item.director]:[],
      genres: Array.isArray(item.genres) ? item.genres.slice(0, 4) : [],
      videos: Array.isArray(item.videos) ? item.videos : [],
    };
  }

  function titles(payload) {
    return (Array.isArray(payload.metas) ? payload.metas : [])
      .filter(
        (item) =>
          item && /^tt\d+$/.test(item.id || item.imdb || item.imdb_id || ""),
      )
      .map(title);
  }

  function pathFor(base, resource, type, id) {
    return `${base}/${resource}/${encodeURIComponent(type)}/${encodeURIComponent(id)}.json`;
  }

  function torrentRoute(entry, directUrl) {
    if (!window.MoonCatAndroid || directUrl || typeof entry.infoHash !== "string") return null;
    const infoHash = entry.infoHash.trim().toLowerCase();
    if (!/^(?:[0-9a-f]{40}|[0-9a-f]{64})$/.test(infoHash)) return null;
    const fileIndex = entry.fileIdx ?? null;
    if (fileIndex !== null && (!Number.isInteger(fileIndex) || fileIndex < 0 || fileIndex > 65535)) return null;
    const filename = entry.behaviorHints?.filename;
    const trackers = Array.isArray(entry.sources)
      ? entry.sources.filter(value => typeof value === "string" && value.length <= 512 && /^tracker:(?:udp|https?):\/\//i.test(value))
          .slice(0, 20).map(value => value.slice(8))
      : [];
    return { infoHash, fileIndex, filename: typeof filename === "string" ? filename.slice(0, 512) : "", trackers };
  }

  function orderedSources(groups, preferred) {
    const unique = new Set();
    return groups
      .flat()
      .filter(Boolean)
      .flatMap(({ entry, provider }) => {
        const url = safeUrl(entry.url);
        const external = safeUrl(entry.externalUrl);
        const torrent = torrentRoute(entry, url);
        const labels = [
          entry.name,
          entry.title,
          entry.description,
          entry.behaviorHints?.filename,
        ]
          .filter(Boolean)
          .join(" ");
        const size = /(\d+(?:\.\d+)?)\s*(GiB|GB|MiB|MB)\b/i.exec(labels);
        const sizeUnits = { gib: 2 ** 30, gb: 1e9, mib: 2 ** 20, mb: 1e6 };
        const bytes =
          Number(entry.behaviorHints?.videoSize) ||
          (size ? Number(size[1]) * sizeUnits[size[2].toLowerCase()] : 0);
        if (
          /\b(?:2160p|2880p|4320p|[48][ ._-]?k|uhd)\b/i.test(labels) ||
          bytes > 6e9
        )
          return [];
        if (!url && !torrent && !external) return [];
        const key = torrent
          ? JSON.stringify([torrent.infoHash, torrent.fileIndex, torrent.fileIndex === null ? torrent.filename : ""])
          : url || external;
        const headers = Object.fromEntries(
          Object.entries(
            entry.behaviorHints?.proxyHeaders?.request || {},
          ).filter(
            ([name, value]) =>
              safeHeader.test(name) &&
              typeof value === "string" &&
              value.length < 2048 &&
              !/[\r\n]/.test(value),
          ),
        );
        const signature = key + JSON.stringify(Object.entries(headers).sort());
        if (unique.has(signature)) return [];
        unique.add(signature);
        const hindi = /\b(?:hindi|hin)\b|हिंदी|हिन्दी/i.test(labels);
        const english = /\b(?:english|eng)\b/i.test(labels);
        const language = (preferred === "hi" ? hindi : english)
          ? 0
          : hindi || english
            ? 1
            : 2;
        const resolution = /\b1080p\b/i.test(labels)
          ? 0
          : /\b720p\b/i.test(labels)
            ? 1
            : 2;
        const seeds =
          Number(
            /(?:👤|👥|🌱|\bseed(?:er)?s?\s*[:=]?\s*)\s*([\d,]+)/i
              .exec(labels)?.[1]
              ?.replace(/,/g, ""),
          ) || 0;
        return [
          {
            url,
            external,
            torrent,
            provider,
            headers,
            name:
              entry.title || entry.name || entry.description || (torrent ? "Torrent source" : "Direct stream"),
            quality:
              resolution === 0 ? "1080p" : resolution === 1 ? "720p" : "",
            language,
            resolution,
            unavailable: Boolean(torrent && /(?:👤|👥|🌱|\bseed(?:er)?s?\s*[:=]?\s*)\s*0\b/i.test(labels)),
            seeds,
            hls: /\.m3u8(?:$|[?#])/i.test(url),
            mime: "",
          },
        ];
      })
      .sort(
        (a, b) =>
          Number(!a.url && !a.torrent) - Number(!b.url && !b.torrent) ||
          Number(a.unavailable) - Number(b.unavailable) ||
          a.language - b.language ||
          a.resolution - b.resolution ||
          Number(!a.url) - Number(!b.url) ||
          b.seeds - a.seeds,
      );
  }

  return {
    fallbacks(streams) {
      if (!streams.length) return [];
      const chosen = [streams[0]];
      const providers = new Set([streams[0].provider]);
      for (const stream of streams.slice(1)) {
        if (!providers.has(stream.provider) && !stream.unavailable && chosen.length < 8) {
          providers.add(stream.provider);
          chosen.push(stream);
        }
      }
      return [...chosen, ...streams.filter(s => !chosen.includes(s))].slice(0, 8);
    },
    cinemeta,
    orderedSources,
    pathFor,
    poster,
    providerJson,
    clearCache:()=>calls.clear(),
    invalidateJson: url => calls.delete(safeUrl(url)),
    rpc,
    safeUrl,
    title,
    titles,
  };
})();
