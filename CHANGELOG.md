# Changelog

## 0.5.8-lazy — 2026-12-13
- **Fixed Solid Grey / Black 3D Scene & Character Vertex Spikes in Lazy JIT (`jit/src/lower.rs`, `jit/src/cache.rs`, Issue `#12`):**
  - Reverted the dead-at-RET EFLAGS optimization introduced in `v0.5.2-lazy` (`acjit-v4`), which discarded live arithmetic EFLAGS across `RET`. In Ubisoft's Scimitar engine this corrupted bone matrices (`c120..c227 = 0x7FC00000`, causing giant character vertex spikes) and turned the 3D camera ViewProjection matrix (`c0..c3 = 0xFFC00000`) into `NaN` on camera handoff in `DataPC_Flashback_Paradise.forge` Part 2 (`GEHEN` / `SPRINTEN` / `KAMERA`) and `DataPC_Present_Room.forge` (Abstergo Lab), causing CPU frustum culling to stop rejecting meshes while the GPU clipped every 3D triangle to zero fragments (solid grey screen with 2D HUD intact).
  - Bumped persistent Lazy JIT cache format to `ACJIT006` (`acjit-v6`) so existing `acjit-v5` device caches are invalidated automatically on upgrade, and updated the Copy Log diagnostic header (`MainActivity.java`) to `acjit-v6`.
- **Cooperative Thread Scheduling, W^X Safety & Crash-Dump Fixes (ported from AC2):**
  - Lowered `PAUSE` to `YieldCheck` and tightened backward-branch yield mask (`0xFFFF` → `0xFFF`) in `jit/src/lower.rs`, plus `sched_yield()` fallback in `Sleep(0)`/`SleepEx(0)`/`SwitchToThread()` (`runtime/src/k32_core.c`) to prevent spin-wait occlusion-query and loading starvation.
  - Added atomic `g_mach_waiters` with priority-ordered FIFO and anti-starvation aging (`runtime/src/core.c`), lock-free `tm_mem_readable()` guards in `tm_dump_state` (`runtime/src/mem.c`), signal-safe `TM_WATCHDOG` (`runtime/src/thread.c`), and `MachineLockRelease` around Cranelift compilation before `WxArena::emit()` (`jit/src/lib.rs`).
- **DXVK D3D9 Float Emulation Config (`android/native/jni_main.c`, `#12`):**
  - Fixed generated `dxvk.conf` to use `d3d9.floatEmulation = True` (supported by DXVK 1.9.2b).
- **Hardware & Host Verification (`v0.5.8`, `versionCode 30`, `0` lifted symbols):**
  - **Host (`x86-64` + `llvmpipe`)**: `acjit-v5` reproduced `2,037` `[NAN_VS]` frames + solid grey Abstergo Lab; `acjit-v6` verified **0 `[NAN_VS]` frames** and full 3D in both `DataPC_Present_Room.forge` and `DataPC_Flashback_Paradise.forge` Part 2 (`GEHEN` / `SPRINTEN`).
  - **Real Android Hardware (Samsung Galaxy Tab S8 Ultra, `SM-X900`, Adreno 730, Android 16, System Vulkan)**: clean upgrade from `v0.5.7` (code 21) → `v0.5.8` (code 30), fresh `acjit-v6` cache, verified full 3D rendering with zero grey screen and zero vertex spikes in **`DataPC_Flashback_Paradise.forge` Part 2 (`KAMERA` + Fountain Plaza, 43 DirectSound voices)** AND **`DataPC_Present_Room.forge` (Abstergo Lab past wake-up cutscene, Desmond / Dr. Vidic / Lucy, `27.8 fps`, `Present 0.3 ms`)**.

## 0.5.6-lazy — 2026-12-09
- **Fixed Touch Coordinate Mismatch on Non-Native Resolutions (`runtime/src/user32.c`, Issue `#13`):**
  - Synchronized `GetClientRect()`, `GetWindowRect()`, `GetSystemMetrics()`, `SystemParametersInfo(SPI_GETWORKAREA)`, `GetMonitorInfo()`, and `tm_user32_client_size()` 1:1 with the active D3D9 render backbuffer size set by `tm_user32_set_render_size()` (on `CreateDevice` and `Reset`). Previously `tm_input_mouse()` scaled touches into the active backbuffer resolution (e.g. `1920×1080`) while `GetClientRect` still reported the native display size (e.g. `2608×1200`), causing touch hitboxes to shift heavily on non-native aspect/resolution modes.
- **Strict D3D9 Float & `pow()` Emulation for Mali & Mobile GPUs (`android/native/jni_main.c`, Issues `#6`, `#12`, `#13`, `#14`):**
  - Versions 0.5.6 and 0.5.7 wrote `d3d9.floatEmulation = Strict` and `d3d9.strictPow = True`. DXVK 1.9.2b ignored `Strict`, leaving float emulation off by default.

## 0.5.5-lazy — 2026-12-07
- **Custom Vulkan Driver Support (`VulkanDriverManager.java`, `Launcher.java`, `MainActivity.java`, `vk_driver.cpp`)**:
  - Added Android SAF import in **Settings** (`IMPORT VULKAN DRIVER (.ZIP / .SO)`) supporting standard Adrenotools `.zip` packages (`meta.json` with `name` + `libraryName` and `.so`) as well as raw ARM64 ELF `.so` files, extracted into app-private `filesDir/drivers/<id>/`.
  - Extended Vulkan driver selector to cycle `Auto | Bundled Turnip | System | Custom (<DriverName>)`, with one-tap removal (`REMOVE CUSTOM DRIVER`) resetting cleanly to `Auto`.
  - Native loader loads custom drivers via `libadrenotools` (`ADRENOTOOLS_DRIVER_CUSTOM`, with `dlopen` secondary fallback) and falls back cleanly to System Vulkan on load/adapter failure without crashing.
- **Diagnostics, Localization & 16-KiB Packaging (`jni_main.c`, `strings.xml`, `CMakeLists.txt`, `build_lazy_all.sh`)**:
  - Upgraded **Copy Log** to prepend a 6-line diagnostic header (APK/JIT version, device/Android, settings, active GPU + Vulkan driver name/path from `last_diag.txt`, GameDir) and filter repetitive teardown spam (`DeleteCriticalSection`/`VirtualFree`).
  - Localized all new driver UI & error strings across all 5 languages (`EN / DE / FR / IT / ES`).
  - Enforced 16-KiB ELF `PT_LOAD` alignment across all native libraries (including `libadrenotools` hooks) plus `zipalign -f -P 16 4` and v2+v3 signing (`--v4-signing-enabled false`).

## 0.5.4-lazy — 2026-12-07
- **Fixed bottom-edge vertical UV streaking and diagonal bottom-right corner cutout on 16:10 / non-16:9 displays (`gfx/d3d9/d3d9_bridge.cpp`)**:
  - `drawQuadAsTriangle()` (the single-triangle workaround for Adreno 830 checkerboard flicker) previously rewrote **every** `DrawPrimitiveUP` triangle-strip quad into an oversized triangle, assuming viewport clipping would match the quad bounds. On 16:10 displays (e.g. Galaxy Tab S8 Ultra `2960×1848`, iPlay 60 `1920×1200`), AC1 renders its 16:9 frame as a letterboxed sub-rectangle (`y = 92..1756`), so the oversized triangle spilled into the bottom letterbox bar with UV clamp-to-edge vertical streaks and a diagonal black cutout at the bottom-right corner.
  - `drawQuadAsTriangle()` now checks that the quad is an axis-aligned rectangle covering the full current viewport (NDC `[-1,1]×[-1,1]` or full viewport pixels `[vp.X..vp.X+W, vp.Y..vp.Y+H]`) before replacing it, leaving sub-rect / letterboxed quads as exact 2-triangle strips.
  - Verified live on Galaxy Tab S8 Ultra (`2960×1848`, 16:10): clean symmetrical 16:9 letterbox bars top & bottom with zero streaking and zero corner cutout (`docs/images/menu-lazy-tabs8.jpg`).

## 0.5.3-lazy — 2026-12-06
- **Fixed black 3D scene / missing world & character geometry on Qualcomm stock Vulkan drivers (`gfx/dxvk9/prepare.py`, addresses #5, #2)**:
  - Backported DXVK **`USCALED`/`SSCALED` vertex-attribute emulation (`D3DDECLTYPE_UBYTE4`, `SHORT2`, `SHORT4`)** via `D3D9SpecConstantId::VertexScaledAttrs` from the Brotherhood/Revelations ports. On Qualcomm Adreno 6xx/7xx stock Vulkan 1.1 drivers that lack `VK_FORMAT_FEATURE_VERTEX_BUFFER_BIT` for `*_USCALED`/`*_SSCALED`, static 3D world meshes (`SHORT4`/`SHORT2`) previously vanished into a black screen while 2D HUD text (`FLOAT`) rendered normally, and skinned character bone indices (`UBYTE4`) read garbage.
  - Backported the **Adreno GMEM keep-depth-stencil fix** (`D3D9DeviceEx::SetDepthStencilSurface`, disable with `AC_VK_KEEP_DS=0`) to keep compatible depth-stencil attachments bound across backbuffer composite → UI transitions when depth/stencil is a D3D9 no-op, eliminating 256-px tile corruption on Adreno 710 (`512.615.84`).
- **Vulkan driver auto-selection & logging hygiene (`android/native/vk_driver.cpp`, `gfx/d3d9/d3d9_bridge.cpp`)**:
  - Narrowed Auto-Turnip to **Adreno 6xx only** (`series == '6'`), keeping Adreno 7xx/8xx on the Qualcomm system Vulkan driver (which works reliably with `SCALED` vertex emulation and avoids Turnip hangs/slowdowns on Adreno 710/730). Adreno 6xx still auto-selects Turnip and now also renders 3D cleanly if it falls back to System.
  - Stopped per-texture `CPU DXT fallback` / `CreateCubeTexture` log spam (now logs once) so `Settings → Copy Log` preserves startup diagnostics (`Vulkan driver:` / RAM profile) and eliminates synchronous `fflush()` stalls during streaming.
- **Lazy JIT `acjit-v5` & SD-card game-data support (`jit/src/lower_fp.rs`, `jit/src/cache.rs`, `MainActivity.java`)**:
  - Fixed XMM register synchronization around `MMX_CVTPI2PS` / `CVTPS2PI` / `CVTTPS2PI` and bumped cache format to `acjit-v5`.
  - `MainActivity.gameDir()` now scans `getExternalFilesDirs(null)` so game data can live on an SD card.
- **First real-device verification of the clean-room Lazy JIT APK (`v0.5.3-lazy`)**:
  - Verified live on **Samsung Galaxy Tab S8 Ultra (`SM-X900`, Snapdragon 8 Gen 1 · Adreno 730 · Android 16 · Qualcomm Vulkan 1.1.128 System driver)**: confirmed `D3D9DeviceEx: Emulating unsupported SCALED vertex formats (UBYTE4=1, SHORT2=1, SHORT4=1)`, `acjit-v5` warm cache (`21,668` functions / `26.7 MB`), Bink intros + AAudio at locked `30.0 fps`, Title Screen, Profile creation + Savegame persistence, and **full 3D Animus Paradise Flashback Tutorial** (`DataPC_Flashback_Paradise.forge`, Altaïr, crowd NPCs, shadows, foliage, HUD, 31 active DirectSound channels; `docs/images/flashback-lazy-tabs8.jpg`).

## 0.5.2-lazy — 2026-12-05
- **Major Lazy JIT ARM64 CPU Performance Pass (`jit/src/`, `acjit-v4` cache)**:
  - Synced the full `acjit-v4` optimization pass from AC2 into AC1:
    - **Dead-at-RET EFLAGS elimination (`jit/src/lower.rs`)**: empirically verified across `AssassinsCreed_Dx9.exe` + `binkw32.dll` (0 post-`CALL` arithmetic flag reads); marks arithmetic EFLAGS dead at `RET` (keeping external tail jumps conservatively flag-preserving), eliminating EFLAGS pack/unpack overhead in ~99% of prologues/epilogues and dead `PF`/`popcnt`/`AF`/`OF`/`CF`/`SF`/`ZF` calculations.
    - **Direct `LastCmp` flag fusion**: fuses `CMP`/`SUB`/`TEST`/`AND`/`OR`/`XOR`/`UCOMI*`/`FCOMI*` directly into native ARM64 `cmp/fcmp + b.cc/csel/cset` sequences.
    - **Register-resident NEON XMM & native SSE/SSE2 lowering (`jit/src/lower_fp.rs`)**: keeps 128-bit XMM registers in ARM64 NEON registers across basic blocks and lowers `MIN/MAXPS/PD`, `RCPPS`/`RSQRTPS`, `CMPPS`/`CMPSS`, `PUNPCK*`, `PSHUFLW`/`PSHUFHW`, `PMOVMSKB`/`MOVMSKPS/PD`, `PMULLW`, `PMIN/PMAX`, saturated add/sub, `PSLLDQ`/`PSRLDQ`, `PEXTRW`/`PINSRW`, and immediate SIMD shifts natively to NEON.
    - **Inline x87 sliding-window IR (`jit/src/lower_fp.rs`, `jit/src/x87.rs`)**: lowers hot x87 FPU ops directly in Cranelift IR with a cold `ac_jit_fp_recenter` boundary helper, plus hoisted `MainTableSlots` base and write-only GPR/XMM call flushes.
  - Verified with **151,315 / 151,315** functions in the full `AssassinsCreed_Dx9.exe` catalog compiling cleanly to AArch64 (`0` errors).
  - Enabled `has_sse3`/`has_ssse3`/`has_sse42` on the x86-64 debug host ISA.

## 0.5.1-lazy — 2026-12-05
- **Synchronous D3D9 occlusion queries enabled by default (`gfx/d3d9/d3d9_bridge.cpp`, fixes #3, #4)**:
  - `AC_SYNC_QUERY` now defaults to **on** (`AC_SYNC_QUERY=0` restores the legacy async stale-cache
    mode). Previously, returning a cached `0` pixel count when a pooled `IDirect3DQuery9` was still
    pending caused buildings, floors, walls, and crowds to flicker or vanish after camera turns
    (especially on MediaTek Dimensity / ARM Mali / Immortalis GPUs).
- **Bundled Mesa Turnip v26.0.0-R8 GMEM + `libadrenotools` for Qualcomm Adreno 6xx/7xx
  (`android/native/vk_driver.cpp`, fixes #2, #4)**:
  - Auto-selects bundled open-source MIT **Mesa Turnip** (`libvulkan_turnip.so`, Vulkan 1.4.335) on
    Qualcomm Adreno 6xx/7xx (e.g. Snapdragon 778G / Adreno 642L) using both kgsl sysfs and a
    SELinux-safe `vkGetPhysicalDeviceProperties` probe (`vendorID == 0x5143`), fixing stock Qualcomm
    Vulkan 1.1 driver crashes/artifacts and enabling hardware BC1–3 texture compression (4×–8× lower
    texture RAM), while leaving Adreno 8xx and MediaTek/Mali GPUs on the System Vulkan driver.
  - Added localized **Vulkan driver** (`Auto (Turnip) | Turnip | System`) selector in Launcher
    Settings (EN/DE/FR/IT/ES) and logs the active GPU/driver + RAM profile into `acrecomp.log`.
- **6 GB RAM OOM crash fixes during level loading (`runtime/src/mem.c`, `runtime/src/k32_core.c`,
  `android/native/jni_main.c`, `runtime/src/ac_d3dx9.c`, fixes #2)**:
  - `VirtualFree(..., MEM_DECOMMIT)` now returns decommitted host pages to Android immediately via
    `madvise(MADV_DONTNEED)` instead of faulting/dirtying them with `memset(0)`, and `MEM_RELEASE`
    avoids faulting whole host pages before discarding them.
  - Adaptive Android UMA DXVK tuning in `jni_main.c`: disables `MADV_HUGEPAGE` on ≤ 6.5 GB devices
    and sets `d3d9.maxAvailableMemory = 512`, `d3d9.evictManagedOnUnlock = True`, and
    `dxvk.numCompilerThreads = 2` on ≤ 6.5 GB phones (1024/2048 MB without eviction overhead on
    8+ GB devices), plus conservative `GlobalMemoryStatusEx` reporting and `D3DXCheckTextureRequirements`
    "any format" (`0`/`0x7FFFFFFF` → `A8R8G8B8`) handling.
- **Lazy JIT performance & stability pass (`jit/src/`, addresses #3, #4)**:
  - Added inline probe-0 fast-path dispatch for direct and indirect `CALL` instructions via
    `HelperId::MainTableSlots` (eliminating `ac_jit_call` / `OnceLock` / `run_loop` overhead on
    ~98% of guest calls), native Cranelift/NEON lowering for `SHUFPS`, `SHUFPD`, `PSHUFD`,
    `UNPCKLPS`/`PUNPCKLDQ`, `UNPCKHPS`/`PUNPCKHDQ`, `CVTPS2PD`, `CVTPD2PS`, and `CVTDQ2PS`,
    `HADDPS`/`HADDPD`/`HSUBPS`/`HSUBPD` support, non-fatal `INT3`, and batched W^X slab loading
    (`acjit-v2` cache).
  - Cherry-picked `pcrecomp` patches `0027` and `0028` for Expert-AOT builds.

## 0.5.0-lazy — 2026-12-02
- Clean-room on-device x86-32 → ARM64 Cranelift Lazy JIT edition (`jit/`, `./build.sh --lazy`,
  `.github/workflows/build-lazy-apk.yml`): zero game files required at build time, strict W^X
  arena, persistent ASLR-safe disk cache (`acjit-v1`), `binkw32.dll` on-device JIT, live Launcher
  JIT progress & cache management.

## 0.4.7 — 2026-11-27
- Second arm64 performance pass (Masyaf village square crowd on AYN Odin 3 at 3.07 GHz Standard
  mode: **42.6–44.8 → 48.8–51.1 fps**, `22.2–23.4 → 19.4–20.3 ms/frame`, **+57% FPS / −11.4 ms**
  from 0.4.4; Animus/Present Room/menus locked at **60.0 fps** with **10× lower CPU load**,
  `16.6 → 1.6 ms` `game+D3D`; ~14.2 ms / locked 60 fps in High Performance 4.32 GHz mode):
  - **`RECOMP_REG_ABI` register-passing ABI** (patch `0026`): every lifted function receives all
    8 x86 GPRs in ARM64 `w0..w7` and returns them as a 2-vector HVA (`v0, v1`), eliminating
    per-call/per-return `_cpu` GPR memory traffic; `ac_call_lifted` loads `w0..w7` and stores
    `stp q0, q1, [x28]`; lifted DLL exports (`binkw32.dll`, `d3d9bridge.dll`) separated cleanly
    from native `void(void)` shims via bit-0 tagged `ac_ic_cache` pointers.
  - **Direct `RECOMP_TAIL` sibling tail calls** (patch `0026`): 38,535 inter-function `jmp`/`jcc`
    sites to lifted targets now emit direct tail branches (`b sub_...`) instead of indirect
    dispatch, plus `xorps`/`xorpd`/`pxor reg, reg` XMM zero-idiom eliminating false entry loads.
  - **Asynchronous `D3DQUERYTYPE_OCCLUSION::GetData`** (`gfx/d3d9/`): eliminates mid-frame
    `D3DGETDATA_FLUSH` GPU pipeline stalls and the `sub_00AA40B0` `SwitchToThread()` spin-loop
    by polling with `flags = 0` and returning the last completed GPU pixel count when still in
    flight (`AC_SYNC_QUERY=1` restores synchronous stall).
  - **Zero-syscall `tm_machine_yield()`** for `SwitchToThread` / `Sleep(0)` / `tm_yield_hook`
    (hands off only when another guest thread is actually queued for the machine lock; kernel
    CPU share on the main thread dropped **8.10% → 0.85%**).
  - **Register-ABI D3D9 COM thunks** (`acD3D9CallBridgeReg`) and hidden 11-instruction naked
    ARM64 `ac_call_shim_reg` trampoline (`ac_call_shim_reg` dropped from 2.47% to <0.25%).

## 0.4.6 — 2026-11-27
- Major arm64 performance pass (Masyaf village square crowd on AYN Odin 3 at 3.07 GHz Standard
  mode: **31.8 → 42.6–44.8 fps**, `31.3 → 22.2–23.3 ms/frame`, **+35% FPS / −8.1 ms**; Animus &
  interiors locked at **60.0 fps**; reaches **60 fps** in Masyaf with the Odin 3 High Performance
  4.32 GHz profile):
  - Native 128-bit NEON SIMD codegen (`V128` vector union ops) and per-function local XMM registers
    in `pcrecomp` (patch `0025`, cuts hot matrix/frustum functions like `sub_00653400` from 457 → 96
    arm64 instructions, 4.0× faster).
  - Pinned guest CPU state (`x28`) and memory base (`x27`) across all lifted functions
    (`-ffixed-x27 -ffixed-x28` + `ac_call_lifted` trampoline), eliminating `mrs TPIDR_EL0` stalls
    and GOT loads on every lifted call.
  - Release-mode `RECOMP_FAST_CALLS` (inline 2048-entry L1 indirect-call cache without per-call
    `g_cur_func` / `g_icall_trace` writes), out-of-line `preserve_most` cold `ac_fp_recentre`
    without `c_fp_top` read-modify-writes, `-fno-stack-protector`, and `-march=armv8.1-a` LSE atomics.
  - Profile-guided LLD symbol ordering (`config/hot_order.txt`, 1,427 hot symbols packed contiguously
    at the front of `.text`) and expanded `-O2` hot file set (`config/hot_files.txt`, 127 files).
  - Direct O(1) COM handle pointer lookup in `d3d9_bridge.cpp`, `try/catch`-free fast path + ThinLTO
    on `ac_d3d9` (D3D9 bridge time −69%, `0.77 → 0.24 ms/frame`), 2 MB-aligned `MADV_HUGEPAGE` guest
    arena, `android:appCategory="game"` and Android ADPF (`APerformanceHintManager`) session hints.
- Fixed a docstring syntax error in `tools/run_lift.py`.

## 0.4.5 — 2026-11-26
- Start screen, import dialogs, settings and touch pad localized in English, German, French,
  Italian and Spanish; follows the device language and switches live from Settings → Language.
- Fixed ZIP import stripping so `Resources/` and `Videos/` are imported cleanly from ZIP archives.
- Release kit: top-level `./build.sh` (folder or ZIP), packed address-only function catalogs in
  `port/catalog/`, full `binkw32.dll` + extra catalog lifting in `tools/build_all.sh`, clean-tree
  audit script, `LICENSE`, `THIRD_PARTY_NOTICES.md`, English and German READMEs.

## 0.4.4 — 2026-11-24
- Dynamic vertex/index buffer shadowing in the D3D9 bridge (copies only changed 64-byte chunks on
  unlock; Masyaf ring-buffer copy volume 9.8 MB → 1.2 MB per frame).

## 0.4.3 — 2026-11-23
- Fixed single-frame checkerboard tile glitches on Adreno 830 by drawing full-screen `DrawPrimitiveUP`
  quads as single triangles (`drawQuadAsTriangle`) and presenting with VSync (`AC_VSYNC=1`).
- Hot-file `-O2` profile (`config/hot_files.txt`, 27 files) alongside `-O0` cold-file pool
  (`config/cold_files.txt`).

## 0.3.2 — 2026-11-23
- AAudio disconnect recovery and silence-fallback audio clock so dialogue and cut-scenes never stall
  if Android reroutes or disconnects the audio stream.
- Verified controller gameplay on device (walking, crowd interaction, camera, 30.0 fps).

## 0.3.1 — 2026-11-23
- DirectInput8 gamepad enumeration + automatic Xbox 360 profile selection when a controller or the
  on-screen touch pad is present.

## 0.2.0 — 2026-11-23
- Statically recompiled `binkw32.dll` (876 functions at `0x18000000`) for logo and intro video
  playback with audio through the DirectSound 8 software mixer (DS3D + AAudio).
- Language selection (German, English, French, Italian, Spanish texts/subtitles) with voice fallback
  to the installed language archives.
- On-screen Xbox-style touch pad and soft-keyboard button for profile names.

## 0.1.0 — 2026-11-23
- First Android arm64 build (`libacrecomp.so` via DXVK 1.9.2b + Vulkan): boots to title screen,
  profile creation, Animus main menu, and loads the first memory on AYN Odin 3.
