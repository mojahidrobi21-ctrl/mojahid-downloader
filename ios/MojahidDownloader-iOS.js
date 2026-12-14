// Mojahid Downloader iOS v1.0 (Scriptable)
// Developer: Mujahid
// Share sheet theke Shortcut diye ashle URL auto boshe jabe.
// Honest limit: iPhone e Android er moto turbo/background/4K guarantee nai;
// download ekta free public server (cobalt) diye hoy, majhe majhe fail korte pare.

const VERSION = "1.0";
const VERSION_CODE = 1;
const UPDATE_URL = "https://raw.githubusercontent.com/mojahidrobi21-ctrl/mojahid-downloader/main/ios/ios-version.json";

// Public cobalt instances (live test 2026-12-14: prothom ta YouTube 720p/MP3/TikTok e kaj koreche).
// Baki gula bot-check chaile error dibe, tokhon porer ta try hobe.
const COBALT_INSTANCES = [
  "https://api.cobalt.liubquanti.click",
  "https://cobaltapi.cjs.nz",
  "https://rue-cobalt.xenon.zone",
  "https://cobaltapi.squair.xyz",
  "https://dog.kittycat.boo"
];
const INVIDIOUS_FALLBACK = "https://yt.chocolatemoo53.com";

const fm = FileManager.local();
const docDir = fm.documentsDirectory();
const dlDir = fm.joinPath(docDir, "MojahidDownloader");
if (!fm.fileExists(dlDir)) fm.createDirectory(dlDir, true);
const historyPath = fm.joinPath(dlDir, "history.json");

function loadHistory() {
  try {
    if (fm.fileExists(historyPath)) return JSON.parse(fm.readString(historyPath));
  } catch (e) {}
  return [];
}
function saveHistory(h) {
  try { fm.writeString(historyPath, JSON.stringify(h.slice(0, 100))); } catch (e) {}
}
function extractUrl(text) {
  if (!text) return "";
  const m = String(text).match(/https?:\/\/[^\s"'<>]+/);
  return m ? m[0] : "";
}
function incomingUrl() {
  // Shortcut / URL scheme theke asa link
  try {
    if (args.queryParameters && args.queryParameters.url) return extractUrl(decodeURIComponent(args.queryParameters.url));
  } catch (e) {}
  try {
    if (args.shortcutParameter) return extractUrl(args.shortcutParameter);
  } catch (e) {}
  try {
    if (args.plainTexts && args.plainTexts.length) return extractUrl(args.plainTexts.join(" "));
    if (args.urls && args.urls.length) return String(args.urls[0]);
  } catch (e) {}
  return "";
}

async function cobaltRequest(url, quality) {
  const isAudio = quality === "mp3";
  const body = isAudio
    ? { url: url, downloadMode: "audio", audioFormat: "mp3" }
    : { url: url, videoQuality: String(quality) };
  let lastError = "";
  for (const inst of COBALT_INSTANCES) {
    try {
      const req = new Request(inst + "/");
      req.method = "POST";
      req.headers = { "Accept": "application/json", "Content-Type": "application/json" };
      req.body = JSON.stringify(body);
      req.timeoutInterval = 60;
      const res = await req.loadJSON();
      if (res && (res.status === "tunnel" || res.status === "redirect") && res.url) {
        return { ok: true, fileUrl: res.url, filename: res.filename || ("video." + (isAudio ? "mp3" : "mp4")) };
      }
      if (res && res.status === "picker" && res.picker && res.picker.length) {
        return { ok: true, fileUrl: res.picker[0].url, filename: "media.mp4" };
      }
      lastError = (res && res.error && res.error.code) ? res.error.code : "unknown";
    } catch (e) {
      lastError = String(e);
    }
  }
  return { ok: false, error: lastError };
}

async function downloadAndSave(url, quality) {
  const r = await cobaltRequest(url, quality);
  if (!r.ok) return r;
  const req = new Request(r.fileUrl);
  req.timeoutInterval = 600;
  const data = await req.load();
  let name = r.filename.replace(/[\/\\:*?"<>|]/g, "_");
  if (!/\.(mp4|mp3|m4a|webm|mov)$/i.test(name)) name += (quality === "mp3" ? ".mp3" : ".mp4");
  const path = fm.joinPath(dlDir, name);
  fm.write(path, data);
  const h = loadHistory();
  h.unshift({ title: name, url: url, quality: String(quality), path: path, date: new Date().toISOString() });
  saveHistory(h);
  return { ok: true, path: path, filename: name };
}

async function invidiousBase() {
  try {
    const req = new Request("https://api.invidious.io/instances.json");
    req.timeoutInterval = 15;
    const list = await req.loadJSON();
    for (const item of list) {
      const info = item[1];
      if (info && info.api === true && info.type === "https" && info.uri) return info.uri;
    }
  } catch (e) {}
  return INVIDIOUS_FALLBACK;
}

async function searchYouTube(q) {
  const base = await invidiousBase();
  const req = new Request(base + "/api/v1/search?q=" + encodeURIComponent(q) + "&type=video");
  req.timeoutInterval = 30;
  const res = await req.loadJSON();
  const out = [];
  for (const v of res || []) {
    if (v.type !== "video") continue;
    let thumb = "";
    if (v.videoThumbnails && v.videoThumbnails.length) {
      const t = v.videoThumbnails.find(x => x.quality === "medium") || v.videoThumbnails[0];
      thumb = t.url.startsWith("http") ? t.url : base + t.url;
    }
    out.push({
      title: v.title || "",
      author: v.author || "",
      duration: v.lengthSeconds || 0,
      thumb: thumb,
      url: "https://www.youtube.com/watch?v=" + v.videoId
    });
    if (out.length >= 20) break;
  }
  return out;
}

async function checkUpdate() {
  try {
    const req = new Request(UPDATE_URL);
    req.timeoutInterval = 15;
    const res = await req.loadJSON();
    if (res && res.versionCode > VERSION_CODE) return res;
  } catch (e) {}
  return null;
}

function esc(s) {
  return String(s == null ? "" : s).replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");
}

function pageHTML(startUrl) {
  const history = loadHistory();
  const histHTML = history.length
    ? history.map((h, i) => `<div class="card"><div class="ct">${esc(h.title)}</div><div class="cm">${esc(h.quality)} • ${esc((h.date || "").slice(0, 10))}</div><div class="rowbtns"><button onclick="act('openfile',${i})">▶ Play</button><button onclick="act('sharefile',${i})">Share / Save</button></div></div>`).join("")
    : `<div class="empty">এখনো কিছু download হয়নি।<br>YouTube/Facebook/TikTok-এ Share → Mojahid Downloader চাপুন।</div>`;
  return `<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<style>
*{box-sizing:border-box;font-family:-apple-system,system-ui,sans-serif;-webkit-tap-highlight-color:transparent}
body{margin:0;background:#0a0f1e;color:#fff;padding:18px 16px 90px}
.brand{display:flex;gap:11px;align-items:center}
.mlogo{width:46px;height:46px;border-radius:14px;background:linear-gradient(135deg,#4c1d95,#7c3aed,#06b6d4);display:flex;align-items:center;justify-content:center;font-weight:900;font-size:21px}
.mlogo b{color:#a3e635}.bn{font-weight:900;font-size:17px}.bs{color:#94a3b8;font-size:11px}
.hero{margin-top:16px;border-radius:22px;padding:16px;background:linear-gradient(135deg,#4c1d95,#7c3aed 45%,#0891b2)}
.hero h2{margin:0;font-size:19px;line-height:1.35}.hero p{margin:6px 0 0;color:#e0e7ff;font-size:12px}
input{width:100%;margin-top:14px;background:#111a30;border:1px solid #26365c;color:#fff;border-radius:999px;padding:14px 17px;font-size:14px;outline:none}
.sec{font-weight:900;font-size:16px;margin:20px 2px 10px}
.chips{display:flex;gap:8px;flex-wrap:wrap}
.chip{background:#16213a;border:1px solid #26365c;color:#dbeafe;border-radius:999px;padding:9px 14px;font-size:13px;font-weight:800}
.chip.sel{background:linear-gradient(90deg,#7c3aed,#0891b2);color:#fff;border-color:transparent}
.qgrid{display:grid;grid-template-columns:1fr 1fr;gap:10px}
.q{background:#111a30;border:1px solid #1f2c4d;border-radius:17px;padding:15px;text-align:left;color:#fff}
.q b{font-size:17px}.q span{display:block;color:#94a3b8;font-size:11px;margin-top:3px}
.q .dl{float:right;width:36px;height:36px;border-radius:50%;background:linear-gradient(135deg,#a3e635,#22c55e);color:#052e16;display:flex;align-items:center;justify-content:center;font-weight:900}
.card{background:#111a30;border:1px solid #1f2c4d;border-radius:17px;padding:12px;margin-top:9px}
.ct{font-weight:800;font-size:13px;line-height:1.4;word-break:break-word}.cm{color:#94a3b8;font-size:11px;margin-top:3px}
.rowbtns{display:flex;gap:8px;margin-top:10px}
.rowbtns button{flex:1;border:0;border-radius:999px;padding:10px;font-weight:900;background:#1e293b;color:#e2e8f0}
.rowbtns button:first-child{background:linear-gradient(90deg,#22c55e,#a3e635);color:#052e16}
.vcard{display:flex;gap:11px;background:#111a30;border:1px solid #1f2c4d;border-radius:17px;padding:10px;margin-top:9px;align-items:center}
.vcard img{width:92px;height:58px;object-fit:cover;border-radius:12px;background:#1e293b}
.empty{color:#94a3b8;text-align:center;padding:22px 10px;font-size:13px;line-height:1.6}
#status{display:none;margin-top:14px;background:#16213a;border:1px solid #26365c;border-radius:16px;padding:14px;font-size:13px;line-height:1.6}
.nav{position:fixed;left:0;right:0;bottom:0;display:flex;background:rgba(13,20,40,.97);border-top:1px solid #1f2c4d;padding:8px 6px 20px}
.nbtn{flex:1;background:transparent;border:0;color:#94a3b8;font-size:10px;font-weight:800;padding:7px 2px;border-radius:13px;line-height:1.5}
.nbtn .ic{font-size:19px;display:block}
.nbtn.sel{background:linear-gradient(135deg,rgba(124,58,237,.9),rgba(8,145,178,.9));color:#fff}
.tab{display:none}.tab.on{display:block}
.note{color:#64748b;font-size:11px;line-height:1.6;margin-top:16px;text-align:center}
</style></head><body>
<div class="brand"><div class="mlogo">M<b>↓</b></div><div><div class="bn">Mojahid Downloader</div><div class="bs">iPhone version ${VERSION} • Developer: Mujahid</div></div></div>

<div class="tab on" id="tab-home">
 <div class="hero"><h2>যেকোনো ভিডিও,<br>এক tap-এ download</h2><p>Share → Mojahid Downloader • 360p–1080p • MP3</p></div>
 <input id="link" placeholder="🔗 ভিডিওর link বসান (বা Share করুন)" value="${esc(startUrl)}">
 <div class="sec">🎬 Video quality বেছে নিন</div>
 <div class="qgrid">
  <button class="q" onclick="dl('360')"><span class="dl">↓</span><b>360p</b><span>ছোট size, তাড়াতাড়ি</span></button>
  <button class="q" onclick="dl('480')"><span class="dl">↓</span><b>480p</b><span>মাঝারি</span></button>
  <button class="q" onclick="dl('720')"><span class="dl">↓</span><b>720p HD</b><span>জনপ্রিয় ⭐</span></button>
  <button class="q" onclick="dl('1080')"><span class="dl">↓</span><b>1080p</b><span>সব ভিডিওতে নাও থাকতে পারে</span></button>
 </div>
 <div class="sec">🎵 Audio</div>
 <div class="qgrid"><button class="q" onclick="dl('mp3')"><span class="dl">↓</span><b>MP3</b><span>শুধু গান/অডিও</span></button></div>
 <div id="status"></div>
 <div class="note">iPhone-এ download free server দিয়ে হয়, তাই মাঝে মাঝে fail হতে পারে — আবার চেষ্টা করুন।<br>4K, turbo speed আর background download শুধু Android version-এ।</div>
</div>

<div class="tab" id="tab-yt">
 <div class="sec">▶ YouTube search <span style="color:#7dd3fc;font-size:11px">sign-in লাগবে না</span></div>
 <input id="q" placeholder="🔎 YouTube-এ খুঁজুন…">
 <div class="chips" style="margin-top:12px">
  <button class="chip" onclick="searchQ('bangla gan')">🎵 গান</button>
  <button class="chip" onclick="searchQ('bangla waz')">🕌 ওয়াজ</button>
  <button class="chip" onclick="searchQ('bangladesh news today')">📰 খবর</button>
  <button class="chip" onclick="searchQ('bangla cinema')">🎬 সিনেমা</button>
 </div>
 <button class="chip sel" style="width:100%;margin-top:12px;padding:13px" onclick="searchQ(document.getElementById('q').value)">Search করুন</button>
 <div id="results"></div>
</div>

<div class="tab" id="tab-lib">
 <div class="sec">আমার ভিডিও</div>
 ${histHTML}
 <div class="note">File গুলো Files app → On My iPhone → Scriptable → MojahidDownloader ফোল্ডারে থাকে।<br>Photos-এ নিতে Share / Save → Save Video চাপুন।</div>
</div>

<div class="nav">
 <button class="nbtn sel" onclick="showTab('home',this)"><span class="ic">⌂</span>Home</button>
 <button class="nbtn" onclick="showTab('yt',this)"><span class="ic">▶</span>YouTube</button>
 <button class="nbtn" onclick="showTab('lib',this)"><span class="ic">▦</span>আমার ভিডিও</button>
</div>
<script>
function showTab(id,btn){document.querySelectorAll('.tab').forEach(t=>t.classList.remove('on'));document.getElementById('tab-'+id).classList.add('on');document.querySelectorAll('.nbtn').forEach(b=>b.classList.remove('sel'));btn.classList.add('sel');window.scrollTo(0,0)}
function bridge(action,params){location.href='md://'+action+'?'+new URLSearchParams(params).toString()}
function setStatus(t){var s=document.getElementById('status');s.style.display='block';s.innerHTML=t}
function dl(q){var link=document.getElementById('link').value.trim();if(!link){setStatus('⚠️ আগে ভিডিওর link বসান, অথবা অন্য app থেকে Share করুন।');return}setStatus('⏳ Download হচ্ছে… app বন্ধ করবেন না। বড় ভিডিওতে সময় লাগতে পারে।');bridge('download',{url:link,quality:q})}
function act(a,i){bridge(a,{index:i})}
function searchQ(q){if(!q||!q.trim())return;document.getElementById('results').innerHTML='<div class="empty">⏳ খোঁজা হচ্ছে…</div>';bridge('search',{q:q})}
function showResults(list){
 var r=document.getElementById('results');
 if(!list.length){r.innerHTML='<div class="empty">কিছু পাওয়া যায়নি। আবার চেষ্টা করুন।</div>';return}
 r.innerHTML=list.map(function(v){
  var d=Math.floor(v.duration/60)+':'+String(v.duration%60).padStart(2,'0');
  return '<div class="vcard"><img src="'+v.thumb+'"><div style="flex:1"><div class="ct">'+v.title.replace(/</g,'&lt;')+'</div><div class="cm">'+v.author.replace(/</g,'&lt;')+' • '+d+'</div><div class="rowbtns"><button onclick="pick(\\''+v.url+'\\')">↓ Download</button></div></div></div>';
 }).join('');
}
function pick(url){document.getElementById('link').value=url;showTab('home',document.querySelectorAll('.nbtn')[0]);setStatus('✅ Link বসানো হয়েছে। এবার quality বেছে নিন।')}
function dlDone(ok,msg){setStatus(msg)}
<\/script></body></html>`;
}

async function main() {
  const startUrl = incomingUrl();
  const wv = new WebView();
  await wv.loadHTML(pageHTML(startUrl));

  wv.shouldAllowRequest = (req) => {
    const u = req.url || "";
    if (!u.startsWith("md://")) return true;
    const parsed = new URL(u);
    const action = parsed.hostname;
    const params = {};
    parsed.searchParams.forEach((v, k) => { params[k] = v; });
    handleAction(wv, action, params);
    return false;
  };

  // Update check (graceful: file na thakle kichu hobe na)
  checkUpdate().then(async (up) => {
    if (!up) return;
    const a = new Alert();
    a.title = "নতুন version আছে 🎉";
    a.message = "Mojahid Downloader iOS v" + up.versionName + " এসেছে। Update করবেন?";
    a.addAction("Update করুন");
    a.addCancelAction("পরে");
    const choice = await a.presentAlert();
    if (choice === 0 && up.script_url) Safari.open(up.script_url);
  });

  await wv.present(true);
}

async function handleAction(wv, action, params) {
  try {
    if (action === "download") {
      const r = await downloadAndSave(params.url, params.quality);
      if (r.ok) {
        await wv.evaluateJavaScript(`dlDone(true, ${JSON.stringify("✅ Download শেষ!<br><b>" + esc(r.filename) + "</b><br>আমার ভিডিও tab-এ পাবেন। Photos-এ নিতে ওখান থেকে Share / Save চাপুন।")})`);
        try { await ShareSheet.present([r.path]); } catch (e) {}
      } else {
        await wv.evaluateJavaScript(`dlDone(false, ${JSON.stringify("❌ Download হয়নি।<br>কারণ: server এখন ব্যস্ত/বন্ধ (" + esc(r.error || "") + ")<br>একটু পরে আবার চেষ্টা করুন, অথবা 720p দিয়ে চেষ্টা করুন। Private/login লাগে এমন ভিডিও হবে না।")})`);
      }
    } else if (action === "search") {
      let list = [];
      try { list = await searchYouTube(params.q); } catch (e) {}
      await wv.evaluateJavaScript(`showResults(${JSON.stringify(list)})`);
    } else if (action === "openfile" || action === "sharefile") {
      const h = loadHistory()[Number(params.index)];
      if (h && fm.fileExists(h.path)) {
        if (action === "openfile") await QuickLook.present(h.path);
        else await ShareSheet.present([h.path]);
      } else {
        const a = new Alert();
        a.title = "File পাওয়া যায়নি";
        a.message = "File-টা হয়তো মুছে ফেলা হয়েছে। আবার download করুন।";
        a.addAction("ঠিক আছে");
        await a.presentAlert();
      }
    }
  } catch (e) {
    try {
      await wv.evaluateJavaScript(`dlDone(false, ${JSON.stringify("❌ সমস্যা হয়েছে: " + esc(String(e)) + "<br>আবার চেষ্টা করুন।")})`);
    } catch (e2) {}
  }
}

main();
