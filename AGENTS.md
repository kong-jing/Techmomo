# AGENTS.md

Android news-reader app (workspace folder "Techmomo"; originally PreRect / CameraPreview). Package: `xyz.kongjing.techmomo`.
The face-detection feature was removed (2026-09). The app opens straight into a native (no
WebView) Techmeme news reader: `NewsActivity` (launcher) parses the techmeme.com/m list HTML,
`ArticleActivity` loads one article at a time and translates the title + paragraphs to Chinese
via the Java-side translator chain. All camera/face code, the prebuilt `libimagelib.so` files and
the old NDK config were deleted (2026-09). The only requests permission is INTERNET. An
*optional* native piece came back at the end of 2026-09: an on-device Qwen3 LLM
(`translate/LocalLLM` + `src/main/cpp`, see "Native code") used for offline translation and
briefing generation — with no model file present it stays dormant and everything runs online.

## Build & environment

- **Gradle 8.13 + AGP 8.7.3 + JDK 17+** (migrated 2026-09 from Gradle 3.3/AGP 2.3.3/JDK 8; system
  JDK 21 works as-is, no JAVA_HOME needed). AndroidX everywhere (`android.useAndroidX=true`);
  support-library code must not come back.
- compileSdk 34, buildTools 35.0.0, minSdk 21, targetSdk 34. `namespace` is set in `app/build.gradle`
  (the manifest has no `package` attr); launcher activity needs `android:exported="true"`.
- Build: single module `:app`. Chinese-mirror setup: Gradle wrapper `distributionUrl` points at the
  Tencent mirror (`mirrors.cloud.tencent.com/gradle/gradle-8.13-bin.zip`); deps resolve via Aliyun
  Maven mirrors in the root `build.gradle`. Gradle 8.13 is also extracted at `C:\AndroidDev\gradle-8.13`.
  Run from the repo root:
  `/c/AndroidDev/gradle-8.13/bin/gradle assembleDebug --no-daemon` (~20s warm).
  APK output: `app/build/outputs/apk/debug/app-debug.apk`. SDK at `C:\AndroidDev\sdk`.
- targetSdk 34 means plain `adb install` works on Android 14+ (no bypass flag, no legacy dialogs).
- Native LLM build (2026-09, see "Native code"): needs NDK **27.2.12479018** (`C:\AndroidDev\sdk\ndk`)
  + CMake 3.22.1 + a llama.cpp checkout at `C:\Android\llama.cpp` (sibling of the repo, NOT in git).
  Without those the C++ build fails; Java-only changes still build if `externalNativeBuild` is
  bypassed, but normally keep the checkout in place. x86_64 emulators work fine (AVX flags are set
  in gradle for exactly that reason).
- `local.properties` is gitignored and currently holds stale macOS SDK paths — point `sdk.dir`
  at the local Windows SDK before building.

## Architecture

- `activity/` — `NewsActivity` (launcher, native news list), `ArticleActivity` (single-article
  reader + translate toggle) and `MorningBriefingActivity` (daily 早报 page, see below).
  `NewsActivity` also translates list headlines in the background
  (dedicated single-thread pool + `mLoadToken` generation guard) and shows each Chinese title
  progressively under the English one in green.
- Multi-source (2026-09-20): the news list is source-switchable via a left drawer
  (`来源` button / title tap; `util/NewsSources` registry + SharedPreferences `ui/news_source`,
  default techmeme). Sources: Techmeme(EN, `TechmemeListParser`), Golem(DE, RSS — ISO-8859-1,
  handled by PageFetcher's XML-decl charset detection), Gigazine(JA), Xataka(ES), IT Chosun(KO),
  plus finance feeds added 2026-09-28 (all plain RSS via `FeedParser`): CNBC(EN top news),
  Yonhap economy `yna.co.kr/rss/economy.xml`(KO), Yahoo! News Japan business
  `news.yahoo.co.jp/rss/categories/business.xml`(JA), wallstreet-online.de
  `rss/nachrichten-unternehmen.xml`(DE — uses `<dc:date>`, so FeedParser falls back to it when
  `pubDate` is absent). e27 was removed 2026-09-28 (unreachable). More finance feeds added
  2026-10-07 (all EN, plain RSS via `FeedParser`, reachability + freshness verified live from CN):
  MarketWatch `feeds.marketwatch.com/marketwatch/topstories/`, Seeking Alpha
  `market_currents.xml`(no description field — summaries stay empty), Fortune `fortune.com/feed/`,
  Motley Fool `fool.com/feeds/index.aspx?id=foolwatch&format=rss`, Financial Post(CA)
  `financialpost.com/feed/`. Rejected during the same sweep: WSJ (`feeds.a.dj.com` answers 200 but
  items are frozen at 2025-01-27), and FT/Bloomberg/Forbes/BusinessInsider/Economist/Yahoo
  Finance/Reuters/Investing.com/Nikkei Asia — all unreachable from CN. All parsers are pure Java implementing `util/ListParser` (regex-based,
  verified against live pages with a plain-JDK harness — see the ParserTest pattern in AGENTS
  history). NewsCache is per-source (`news_cache_<id>.json`, techmeme keeps legacy
  `news_cache.json`). Translation is source-language aware: `Translator.translate(text, langCode)`
  (MyMemory langpair / Google sl parameterize; Youdao auto-detects) and `LocalLLM.translate(text,
  langZh)` build the prompt per language; `ArticleActivity` receives the lang via intent extra.
  Unreachable sources fail gracefully into the retry state (logcat tag NewsActivity shows the
  exception).
- 早报 / morning briefing (2026-09, v2.2): header "早报" button in `NewsActivity` opens
  `MorningBriefingActivity`. `util/BriefingGenerator` builds the digest from the `NewsCache` list.
  Generation order (2026-09-12): **1. on-device Qwen3 via `LocalLLM.complete`** (system prompt
  forces 简体中文, forbids English sentences and repeated 【】 marks; `tidy()` strips inline
  section marks and markdown; footer "(由端侧 Qwen3 模型离线生成)") → 2. opportunistic no-key
  Pollinations POST (`text.pollinations.ai/openai`; **anonymous budget effectively exhausted
  2026-09**, instant 402, rarely fires) → 3. local composer: top story + MyMemory-translated
  summary, remaining titles via `peekCached`, keyword topic analysis (AI/硬件/监管/安全 buckets)
  for the trend line, footnoted "(AI 接口暂不可用,以上由本地引擎整理分析)". All three share the
  【头条】/【要点】/【趋势】 structure. Result is cached per-day
  (`files/briefing_YYYY-MM-DD.txt`, tmp+rename) so the day's briefing renders instantly on
  re-entry; delete the file (install the debug APK and `adb shell run-as xyz.kongjing.techmomo rm
  files/briefing_...`) to force regeneration. Header "播报" toggles system
  `android.speech.tts.TextToSpeech` (lazy init, `Locale.SIMPLIFIED_CHINESE`, utterance id
  "briefing"); 播报/停止 state flips via `UtteranceProgressListener`. TTS hardening (after a
  "no sound" report): `isLanguageAvailable` gate before speaking — missing voice data toasts and
  jumps to `INSTALL_TTS_DATA` (fallback `com.android.settings.TTS_SETTINGS`); media stream volume
  auto-raised from 0 with a toast (`ensureAudible`); `onError` toasts unless the user had just
  pressed 停止; clicks within 600ms of page creation are ignored (touch passthrough from the
  launching tap could otherwise start playback by itself). TTS text strips 【】 to sentence
  breaks. The generator is blocking and must run off the main thread.
- Performance model (2026-09): cold start renders the disk-cached list instantly (`util/NewsCache`,
  internal storage `news_cache.json`) then refreshes over network in the background — verified by
  airplane-mode cold start. Translation cache is persisted too (`Translator.attach(cacheDir)`
  writes `trans_cache.txt`, debounced 3s; called first thing in both activities); `peekCached`
  hydrates list titles offline. List-title translation runs on a 3-thread pool and UI refreshes
  are coalesced (350ms) to avoid notifyDataSetChanged storms. Free-API etiquette: don't raise
  concurrency — MyMemory rate-limits, and failures show up as untranslated text, not errors.
- `translate/Translator` — free no-key translation chain: MyMemory → Youdao aidemo → Google (gtx),
  with a ConcurrentHashMap cache; returns null on failure (caller keeps original text). MyMemory is
  the only source verified working as of 2026-09 (aidemo returns 500, Google blocked in CN), hence
  the default order. Since 2026-09-12 `translateOnce` consults **`LocalLLM` first** (texts ≤600
  chars when the model is loaded) and again as last-resort after all APIs fail.
- `translate/LocalLLM` (2026-09-12) — on-device Qwen3 via JNI/llama.cpp, dormant until a `*.gguf`
  exists. `init(Context)` (called right after `Translator.attach` in all three activities) loads
  the **largest** `models/*.gguf` found under `getExternalFilesDir(null)` then `getFilesDir()`, on
  a single-thread pool; `isReady()` gates everything. ChatML template with `/no_think` hardcoded in
  `qwen_jni.cpp`; `<think>…</think>` is stripped Java-side; `complete()` is synchronized
  (single-flight — title pool and briefing queue on the same lock). Model placement from CLI:
  `MSYS_NO_PATHCONV=1 adb push C:/path/model.gguf /data/local/tmp/` then
  `adb shell run-as xyz.kongjing.techmomo cp /data/local/tmp/model.gguf files/models/` (Git Bash
  mangles /data paths without the env var, but local paths must stay Windows-style). Qwen3-1.7B
  Q4_K_M ≈1.22GB (bartowski HF repo via hf-mirror.com; official Qwen repo only ships Q8_0).
  Speeds seen: model load 3.6-5.2s; x86_64 emulator (2 vCPU) ≈2 t/s → ~100-token briefing ≈90-200s;
  arm64 phones (NEON, more cores) should be several times faster.
- `util/PageFetcher` + `util/TechmemeListParser` + `util/ArticleTextExtractor` — pure-Java (no
  Android imports) page fetch, list-page parsing, and article text extraction, so the parsing logic
  can be tested with a plain JDK against live pages.

## Native code

The camera-era native code was removed 2026-09. Back since 2026-09-12 for the on-device LLM:
`src/main/cpp/qwen_jni.cpp` + `CMakeLists.txt` compile **llama.cpp** (master checkout at
`C:\Android\llama.cpp`, cloned via the gh-proxy.com mirror; NOT part of this repo) statically into
one `libqwen_jni.so` per ABI (`BUILD_SHARED_LIBS=OFF`, `c++_static`). Details that WILL bite again:

- The llama.cpp checkout needs two local patches (upstream may fix them eventually): 
  `src/llama-mmap.cpp` — bionic <API 23 lacks `posix_madvise`/`POSIX_MADV_*`, shimmed to
  `madvise`/`MADV_*`; `ggml/src/ggml-cpu/arch/x86/repack.cpp` — two `ggml_fp16_t*` params must be
  `const ggml_fp16_t*` or AVX builds fail.
- abiFilters are **arm64-v8a + x86_64 only** — armeabi-v7a breaks on fp16 intrinsics
  (`vld1q_f16` in llamafile/sgemm.cpp); v7a devices degrade gracefully to online translation.
- ggml's CMake defaults disable ALL x86 ISA on Android → emulator inference ~20× slow; gradle
  passes `-DGGML_AVX=ON -DGGML_AVX2=ON -DGGML_FMA=ON -DGGML_SSE42=ON` (no effect on arm64).
- Gradle compiles C++ at **-O0 in debug** — `cppFlags "-O2"` in defaultConfig is load-bearing
  (5-10× inference speedup). Don't remove it.
- New llama.cpp API (master, 2026-09): `llama_model_load_from_file` → `llama_init_from_model`,
  `llama_memory_clear(llama_get_memory(ctx), true)` (not `llama_kv_cache_clear`), `llama_vocab_is_eog`,
  7-arg `llama_detokenize`, `llama_model_params.load_mode = LLAMA_LOAD_MODE_MMAP` (not `use_mmap`),
  `llama_batch_get_one` (only last position gets logits when logits=nullptr).
- Release builds keep the native lib; R8 rule in `proguard-rules.pro` keeps `LocalLLM`'s native
  methods. APK grows by ~2.5-3MB per ABI (llama.cpp static), NOT by the model size — the GGUF
  never ships inside the APK.

## Git hygiene

- `app/.externalNativeBuild/` build artifacts are **tracked in git** even though `.gitignore` lists
  them (rule was added after they were committed). This makes `git status` noisy — ignore the noise;
  don't bulk-untrack or delete them unless asked.
- Commit messages and code comments are frequently in **Chinese** — match the surrounding style.

## Conventions

- Old-school Java: `m`-prefixed fields, Chinese Javadoc, manual singletons (`getInstance()`).
- minSdk 21: keep code style consistent with existing classes (old-school Java is fine; the code
  base predates lambdas).
- There is no test suite: the stale template tests (`xyz.knjin.camerapreview` androidTest/unitTest,
  which broke on `android.test` removal) were deleted 2026-09 — verify changes by building, not by
  running tests. `.travis.yml` is vestigial.
- News UI design language: "editorial ink" — palette in `values/colors.xml` (ink #17181C text,
  paper #FFFFFF surfaces, canvas #F4F5F7 list bg, hairline #E9EAEE, accentBlue #2E5AAC actions,
  muted green for translations), rounded CardView items. Do NOT set `android:clickable="true"` on
  ListView item children — it swallows `onItemClickListener` (this bug shipped once already).
- Day/night mode: theme is `Theme.AppCompat.DayNight.NoActionBar`; dark palette lives in
  `values-night/colors.xml` (same semantic color names, auto-applied). Status bar is immersive
  (`statusBarColor=@color/paper`); `values-v23` sets `windowLightStatusBar=true` for light mode and
  `values-night-v23` sets it to false. In-app toggle is the header "夜间/日间" button
  (`util/NightMode`, SharedPreferences `ui/night_mode`: system/light/dark; long-press resets to
  follow-system). Activities call `NightMode.apply(this)` first thing in `onCreate`. Do NOT
  hardcode text colors in activity code — use `ContextCompat.getColor(..., R.color.*)` so night
  mode works.
- Typography: the whole app renders in **Source Han Serif SC (思源宋体)** — Regular subsetted to
  ASCII + full GB2312 + punctuation, Bold to GB2312 level-1 (3755 chars) only (~7.4MB total in
  `res/font/source_serif_*.otf`, family `@font/editorial_serif`, applied theme-wide via
  `fontFamily`). Rare level-2 chars in bold text fall back to system sans — accepted trade-off for
  size. Full fonts are NOT committed; regenerate with the fontTools script kept at
  `.gradle/subset_fonts.py` (source OTFs from npmmirror package `@fontpkg/source-han-serif-sc`).
  Gotcha: `setTypeface(null, Typeface.BOLD)` in code resets the theme font to system default —
  use `view.setTypeface(view.getTypeface(), Typeface.BOLD)` instead (bug shipped once).
- English source text is run through `TechmemeListParser.normalizeTypo` (curly quotes/dashes/… →
  straight forms) because Source Han Serif renders curly quotes with full-width gaps; relative
  times are localized to Chinese in `localizeTime` ("30 minutes ago" → "30分钟前").
- Ship **release** builds: `gradle assembleRelease` applies R8 + `shrinkResources` and is signed
  with the debug key so it installs directly (~7.2MB vs 11.6MB debug). versionCode/Name at
  4/"2.2" (2026-09).
- Launcher icon (2026-09): "T." monogram referencing Techmeme's serif wordmark — Georgia Bold
  white T + green dot on ink. Adaptive icon in `mipmap-anydpi-v26` (bg `@color/ink`, fg
  `ic_launcher_foreground` PNGs) plus legacy square/round PNGs in every density. Regenerate with
  the PIL script kept at `.gradle/gen_icons.py` (not committed).
- Styles live in `values/` (+ `values-v23`, `values-night-v23` overrides) — there is no
  `values-v21/styles.xml` (minSdk 21 makes the base file enough).
