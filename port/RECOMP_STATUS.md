# Assassin's Creed (PC) → Android (arm64) — static recompilation status

Evidence ledger. "Verified" means executed and observed; everything else is marked.

## Gate 0 — target (verified by static inspection, 2026-11-23)

| Item | Evidence |
|---|---|
| Source | GOG installer `setup_assassins_creed_1.02_v2_(german)_(28524)` (.exe + 2 .bin, 6.0 GB), extracted with innoextract 1.9 to `ref/game/` (6.9 GB), originals untouched |
| Main module | `AssassinsCreed_Dx9.exe` PE32 x86, 24,666,760 bytes, SHA-256 `2fa8d50c…a713`, MSVC 2005 (linker 8.0), static CRT |
| Layout | image base 0x00400000, entry 0x00F9F445, `.text` 0x401000–0x167B7B3 (19.4 MB), **no base relocations**, static TLS (0x2A1 bytes, callbacks at 0x0168010C), 14,349 SafeSEH handlers, 178 exports |
| Imports | 260 across 17 DLLs: kernel32 157, user32 32, ws2_32 30, binkw32 14, advapi32 7, d3d9 `Direct3DCreate9`, d3dx9_36 `D3DXGetShaderConstantTable` + `D3DXCheckTextureRequirements`, dsound (ordinals 2, 11), eax.dll #6 (`EAXDirectSoundCreate8`), xinput1_3 (ordinals 2–4), dinput8, winmm, wininet, iphlpapi, ole32, shell32 |
| Graphics choice | DX9 executable (no runtime shader compilation; the DX10 executable imports `D3D10CompileShader`) |
| Data | 18 `DataPC*.forge` archives (6.1 GB), `Videos/*.bik`, `Resources/`, `DefaultBindings.map` |
| Bundled DLLs | `binkw32.dll` (Bink video, 193 KB), `eax.dll` (EAX DirectSound wrapper) |

## Route (decided)

- AOT PE32 with pcrecomp `disasm32` + `lift32` (35548b8 + Trackmania port patches 0001–0021 + own
  0022: pass-1 linear scans stop at already decoded instructions; a 100 KB function went from
  2.4 M decodes / 50 s to 1 s).
- Function seeds without relocations: entry, RTTI virtual methods (27,121), structural vtable
  scan (44,361), exports, TLS callbacks; data-pointer scan and branch closure inside disasm32.
- Runtime from the owner's Trackmania Turbo port (4 GB guest space, machine lock, TLS register
  file, PE loader, strict stops on unimplemented imports/instructions/indirect targets), with
  Assassin's Creed additions in `runtime/src/ac_*.c` (ANSI Win32 variants, INI read/write,
  XInput 1.3 ordinals, D3DX9 constant tables, first-stage audio/Bink stubs).
- Direct3D 9: guest COM bridge from nfsu2-recompiled (MIT) over DXVK native 1.9.2b d3d9
  (Android WSI, BC fallback), one runtime shim per (interface, method) as guest vtable entries.

## Milestones

| Milestone | State |
|---|---|
| M0 target inventoried | **verified** |
| M1 catalog + lift | **verified** 2026-11-23: 151,315 functions (7 discovery rounds, 26 min), 32.0 M lines C in 384 files, 0 lift failures, 348 RECOMP_UNIMPL sites (data decoded as code: arpl/bound/int/BCD/privileged; real x87 `ficom` ×8 and SSE3 `fisttp` ×2 noted), 62 functions with C++ try blocks wrapped (tools/eh_funcs.py), 5 branches into undecoded code guarded |
| M2 desktop host boots game code | **verified** 2026-11-23 (Linux x86-64, Xvfb + lavapipe, run 17): CRT init, 7 engine threads, DARE audio on the DirectSound mixer, DirectInput8, overlapped reads of `DataPC*.forge`, `ScimitarEngineWindowClass` window, Direct3DCreate9 → DXVK device, intro videos requested (skipped by the Bink stub), **title screen "Press Any Key To Continue" rendered** (`work/run17.png`, local only) |
| M3 Android boots game code | **verified on device** 2026-11-23: AYN Odin3 (Snapdragon 8 Elite, Android 15), APK 0.1.0 (152 MB, `libacrecomp.so` 641 MB, -O1, 3 huge cold files -O0), game data in the app's external files dir |
| M4 interactive menu | **verified on device**: title screen 1920x1080 via DXVK on Adreno, "Press Any Key", profile creation with the Android soft keyboard (paced key presses), main menu NEW/CONTINUE/OPTIONS/EXIT, profile + save files written |
| M5 gameplay | **partly verified on device**: NEW loads the first memory (`DataPC_Flashback_Paradise.forge`, ~20 s), Abstergo lab dialogue finishes, Animus training crowd + Masyaf village square render and play with physical controller (walking, camera, crowd interaction) at 30.0 fps locked, or 60.0 fps in menus/Animus/interiors (`1.6 ms` CPU) and 48.8–51.1 fps in Masyaf crowds (3.07 GHz Standard mode; ~14.2 ms / 60 fps headroom at 4.32 GHz High Performance). Not yet verified: combat, later memories, full campaign |
| M6 audio, videos, language | **verified on host** 2026-11-23: the game's own `binkw32.dll` is lifted as a module at 0x18000000 (876 functions, 0 lift failures; patch 0024) and plays the logo/intro videos (frames captured); Bink audio runs through the DirectSound mixer (WAV capture: peaks 0.36 during the logo and intro, silence in between). DARE (the game's sound engine) streams a 48 kHz stereo buffer ~85 ms ahead of the play cursor plus 80 DS3D voices. Language: registry emulation (`Language`, `InstallDir`), German/English/French/Italian/Spanish texts verified on the title screen; voice archives the installation lacks fall back to the installed one (GOG DE: German) |
| M7 clean-room Lazy JIT edition (`v0.5.0-lazy` → `v0.5.3-lazy`) | **verified on device** 2026-12-06 (Galaxy Tab S8 Ultra, SM-X900, Adreno 730, Android 16, Qualcomm Vulkan 1.1.128 System driver) & AArch64 cross-sweep (151,315/151,315 functions, 0 errors): clean-room Rust `iced-x86` + Cranelift x86-32 → ARM64/x86-64 JIT (`jit/`, `acjit-v5`, dead-at-RET EFLAGS, `LastCmp` fusion, register-resident NEON XMM, inline x87, probe-0 `CALL` fast path, `MMX_CVTPI2PS`/`CVTPS2PI` XMM sync), strict W^X arena, bundled Mesa Turnip (auto on Adreno 6xx only), DXVK `USCALED`/`SSCALED` vertex-format emulation (`UBYTE4`/`SHORT2`/`SHORT4`), Adreno keep-DS tile fix, synchronous D3D9 occlusion queries, 6 GB RAM OOM fixes, and SD-card game-dir detection. Live device run (`v0.5.3-lazy`, `0` lifted symbols) confirmed `D3D9DeviceEx: Emulating unsupported SCALED vertex formats (UBYTE4=1, SHORT2=1, SHORT4=1)`, `acjit-v5` warm cache (`21,668` functions), Bink intros + AAudio at `30.0 fps`, Title Screen, Profile/Savegame write, and full 3D Animus Paradise Flashback Tutorial (`DataPC_Flashback_Paradise.forge`, Altaïr, crowd NPCs, foliage, shadows, HUD, 31 DirectSound buffers; `docs/images/flashback-lazy-tabs8.jpg`). |
| M8 Lazy JIT `acjit-v6` EFLAGS/NaN & scheduling fix (`v0.5.8`, code 30, Issue #12) | **verified on host & device** 2026-12-13: on Linux x86-64 host (Xvfb + lavapipe, `640x480`, `AC_SYNC_QUERY=1`), reproduced the exact Odin 3 Issue #12 solid grey screen in `DataPC_Present_Room.forge` under `acjit-v5` — `SetVertexShaderConstantF` received `NaN` in bone matrices (`c120..c227 = 0x7FC00000`) during the wake-up cutscene and `NaN` in the camera ViewProjection matrix (`c0..c3 = 0xFFC00000`, 2,037 frames) on camera handoff, causing CPU frustum culling to pass all meshes while the GPU clipped every 3D triangle to 0 fragments. Reverted the dead-at-RET EFLAGS optimization in `jit/src/lower.rs`, bumped cache format to `ACJIT006` (`acjit-v6`), and ported AC2's proven cooperative scheduling/W^X fixes (`PAUSE` yield + `0xFFF` backedge mask, `k32_core.c` `sched_yield` fallback, `core.c` atomic `g_mach_waiters` + priority/anti-starvation aging, `mem.c` `tm_mem_readable`, signal-safe `thread.c` watchdog, `lib.rs` `MachineLockRelease` around Cranelift codegen before `WxArena::emit()`). Re-testing `acjit-v6` on host verified **0 `NaN` VS constant frames** and full 3D rendering continuously in both `DataPC_Present_Room.forge` and `DataPC_Flashback_Paradise.forge` Part 2 (`GEHEN` / `SPRINTEN`). **Verified live on real Android hardware** (Samsung Galaxy Tab S8 Ultra, `SM-X900`, Adreno 730, Android 16, System Vulkan, APK `v0.5.8` code 30, `0` lifted symbols, SHA-256 `a203e69e…22da`): clean upgrade over `v0.5.7` code 21, fresh `acjit-v6` cache, full 3D rendering with zero grey screen and zero vertex spikes in both `DataPC_Flashback_Paradise.forge` Part 2 (`KAMERA` + Fountain Plaza, live walking & camera pan, 43 DirectSound voices) and `DataPC_Present_Room.forge` (Abstergo Lab past wake-up cutscene, Desmond / Dr. Vidic / Lucy, `27.8 fps`, `Present 0.3 ms`, 10 DirectSound voices). |

## Build-only evidence (not a game run)

- 2026-11-23: DXVK d3d9 (`libac_dxvk9.a`) and the bridge (`libac_d3d9.a`) compile for Linux
  x86-64 (clang 14) and Android arm64 (NDK r27); 54 DXVK built-in shaders validated for Vulkan 1.1.

## Lifter bugs found with the Unicorn oracle

`tools/diag/replay.py` replays ORIGINAL x86 code from a guest snapshot (runtime hooks in
`runtime/src/ac_game.c`, `AC_DIAG_*` variables) and compares memory with the lifted run.

1. **rep movs with overlapping destination ahead of the source** (patch 0023). Host run 1
   crashed at 0x00928F00 (Judy-array copy loop): JudyLIns returned PPJERR, errno 9 (corrupt),
   Judy line 1629, on insert 845. The oracle ran the same loop from the same snapshot through
   all 2,164 inserts; per-insert results matched up to 844; the only memory difference before
   845 was a 1,200-byte JP table at 0x03B9E740 whose type bytes (0x0A) the original writes at
   insert 753 with `mov [ebp],ebx; mov [ebp+4],edx; mov ecx,0x3e; rep movsd` from ebp to
   ebp+8 (pattern fill). lift32 emitted memmove, which does not replicate. Fixed by
   `recomp_rep_movs` (element-wise in the DF direction when the destination is ahead).
2. **Overlapped file I/O** (runtime): `Gear::AsynchDevice` reads the forge archives with
   OVERLAPPED offsets and events; ReadFile ignored the OVERLAPPED, so the loader waited forever.
   ReadFile/WriteFile now run at the OVERLAPPED offset, complete synchronously, set
   Internal/InternalHigh and signal hEvent; GetOverlappedResult reports EOF/errors.
3. Runtime additions for this boot: DirectSound 8 software mixer with DS3D (`ac_dsound.c`),
   D3D9 volume-texture locks (bridge), extra catalog for indirect-only targets
   (`config/extra_funcs.txt`, `tools/add_extra.sh`; 2 so far).
4. **binkw32.dll** needed 34 more imports (user32 window helpers, gdi32 for its BinkBuffer
   blitter, waveOut for its own sound output, Get{Windows,System}DirectoryA); the game uses
   neither the blitter nor waveOut (frames are copied into D3D textures, sound goes through
   BinkOpenDirectSound), so these answer plausibly without doing anything.
5. **Build memory**: the 251 MB generated file was OOM-killed when compiled next to 13 other jobs;
   the cold files now form their own object library in a ninja pool of depth 1.
6. **Controller detection** (runtime): the game never polled XInput. It looks for game
   controllers with IDirectInput8::EnumDevices(DI8DEVCLASS_GAMECTRL) and only then (for an Xbox
   360 pad, checked with XInputGetCapabilities) polls XInputGetState. The runtime enumerated
   nothing. Controller 0 is now also a DirectInput gamepad presented like Windows presents an
   Xbox 360 pad (VID 045E / PID 028E, X/Y, Rx/Ry, Z = triggers, 10 buttons, POV); host run
   `xin2`: EnumDevices reported → CreateDevice → XInputGetCapabilities(0) → XInputGetState(0)
   polled every frame. The Android touch pad and any controller feed slot 0.
7. **Input device of the profile**: the game reads `[Input] SelectedInput` from the profile's
   `.map` (and `Default.map` before a profile is loaded); unset means keyboard + mouse, and then
   the controller only works after choosing it in Optionen → Steuerung ändern. The runtime now
   answers "Controller (XBOX 360 For Windows)" when the value is unset and controller 0 (a real
   pad or the touch pad) is present; a choice made in the game is written to the `.map` and wins
   (`AC_INPUT=keyboard` keeps the game's default). Device run 0.3.1: intro videos and title
   skipped with A, profile list navigated with the D-pad, main menu with D-pad/A/B, NEU started
   the game - controller only.
8. Background apps on a shared test device can take focus; the game pauses and resumes cleanly
   where it was (verified), though unattended tests can be interrupted.
9. **Stuck cut-scenes = frozen audio clock** (runtime, 0.3.2). The opening lab dialogue looped
   for 10+ minutes on the Odin3. DARE advances dialogue when streamed speech has played, which
   needs moving DirectSound play cursors; those were driven only by the AAudio data callback. Another
   app started a VOICE_COMMUNICATION capture, the audio route
   changed, our stream was disconnected and AAudio never called back again. Now an error callback
   reopens the stream (supervisor thread), and the supervisor mixes into silence whenever no
   callback has come for 100 ms, so game timing never depends on the audio device. First version
   had an unsigned age underflow (callback stamping after `now`) that made the fallback mix in
   parallel; fixed before release. Device run 0.3.2: audio statistics every 10 s without gaps,
   9 buffers / peak 0.64 during the lab dialogue (speech), the dialogue ends after ~5 min and the
   Animus training area loads.
10. **Controller in gameplay verified on device** (0.3.2): menus with D-pad/A/B, left stick walks
   Altaïr into the crowd (next tutorial "Friedliches Stoßen" appears), right stick turns the camera,
   Y switches the camera in the lab dialogue. Measured 30.0 fps (SurfaceFlinger, 33.3 ms per frame).
11. **Checkerboard flicker (fixed in 0.4.3)**. Screen recordings on the Odin3 (Adreno 830, Qualcomm
   driver 512.800.72), analysed frame by frame (`work/rec`, local only):
   - The fault: single frames in which the lower-right half of the picture shows other data in 2 of
     every 3 32-px tiles (diagonal stripes = the 3 GPU slices): a flat colour in the Animus menu, a
     shifted copy of the scene in Masyaf. The game's post-processing (StretchRect of the back buffer,
     ~15 bloom/blur passes, composite back) draws every pass as a 4-vertex `DrawPrimitiveUP` triangle
     strip; its second triangle is exactly that lower-right half. An in-game check (`AC_FRAME_CHECK=1`,
     back buffer sampled to 48x27 before Present) shows the same single-frame jumps, so the fault is in
     the rendered image, not in the recording path (the compositor scans the game layer out as a
     hardware overlay).
   - Measured in the Animus menu, 120 s each: 19-39 glitches without vsync or with the 30 fps limiter;
     barriers in DXVK only reduced them (render-pass barriers 3, full barrier after every render pass
     19, host-write barrier 4, acquire fence 10, GPU idle after every Present 19); 60 fps paced by vsync
     alone showed 0. The driver mechanism stays unknown.
   - **Fix** (`drawQuadAsTriangle` in `gfx/d3d9/d3d9_bridge.cpp`): a UP strip whose 4 vertices form a
     parallelogram of plain floats with constant w is drawn as one triangle covering the same pixels
     (all attributes interpolate linearly, identical image; `AC_UP_TRI=0` turns it off). 30 fps mode:
     0 glitches in 120 s (before 17-39); Animus menu screenshot identical apart from its animation;
     Masyaf crowd walk at 36 fps: 0 in 25 s, post-processing intact.
   - The app also always presents with vsync now (`AC_VSYNC=1`); the 30 fps setting adds the frame
     limiter on top. DXVK experiment switches stay off by default (`AC_VK_RPBARRIER`, `AC_VK_RPFULL`,
     `AC_VK_HOSTBARRIER`, `AC_VK_ACQFENCE`, `AC_VK_PRESENTWAIT`; `gfx/dxvk9/prepare.py`).
   - Diagnostics added: `AC_D3D_TRACE=1|2`, `AC_D3D_DUMP_FILE=<path>` (all D3D9 calls of the next frame
     with vertex data when that file appears), `AC_FRAME_CHECK=1`, DXVK hazard log.
   - Not bugs: white full-screen flashes with a ~0.7 s fade (the game's Animus transitions) and edge
     shimmer on foliage while the camera moves (Multisampling=0).
12. **Dynamic buffer locks (0.4.3)**. The game streams UI and particle vertices through a 32 KB ring,
   locking NOOVERWRITE from the current offset to the end of the buffer (1,274 locks per Animus-menu
   frame, 394 in the Masyaf village square); the bridge copied every locked range in and out (81 MB per
   menu frame, 9.8 MB per Masyaf frame). Dynamic vertex/index buffers now get a persistent guest copy
   and a host mirror; unlock writes back only changed 64-byte chunks, after a DISCARD the locked range
   once (`AC_VB_SHADOW=0` = old path; per-frame statistics in the 5 s frame log). Host: Animus menu
   renders correctly. Odin3, Masyaf village square, same scene: 9.8 MB -> 1.2 MB copied per frame,
   0.37 -> 0.31 ms per frame; frame time unchanged (35.5 ms, 28 fps). The copies were cheap on this
   device (~30 GB/s); the crowd frame time is spent in the recompiled game code itself (earlier
   profile: 81% libacrecomp.so spread over many functions, 10% Adreno driver).
   - Found on the way: the game streams UI/particle vertices through a 32 KB ring buffer, locking
     `NOOVERWRITE` from the current offset to the end of the buffer (1,274 locks per Animus-menu frame);
     the bridge copies each locked range in and out (~80 MB per frame), a CPU cost to remove next.
13. **Arm64 60 fps optimization pass (0.4.6, verified on Odin 3)**. Profiled Masyaf village square
    (105 NPCs, 1080p, `ShadowDistance=4`, `TM_MAX_FPS=60`, `AC_VSYNC=1`) with `simpleperf record`
    and `simpleperf stat` on the AYN Odin 3 (Snapdragon 8 Elite, Android 15):
    - Baseline (0.4.4, 3.07 GHz Standard power cap): **31.8 fps** (`game+D3D 31.3 ms`, `Present 0.1 ms`),
      95.5% of 1 core on main guest thread (78.9% lifted code, 5.7% DXVK, 2.5% runtime, 2.1% D3D9 bridge).
    - Pass 1 (patch `0025` native 128-bit NEON SIMD + per-function local XMM + `_mb`/`_cpu` local
      helpers + 512 IC cache + 77 `-O2` hot files): `sub_00653400` 457 → 96 arm64 insns (4.0× faster),
      `sub_01176DE0` ~450 → 98 insns (2.4× faster). Masyaf: **40.1 fps** (`24.8 ms`, −6.5 ms).
    - Final 0.4.6 (`-ffixed-x27 -ffixed-x28` for `_mb`/`_cpu` + `ac_call_lifted`, `RECOMP_FAST_CALLS`
      inline 2048-entry `ac_ic_cache` without `g_cur_func`/`g_icall_trace`, out-of-line `preserve_most`
      cold `ac_fp_recentre` without `c_fp_top`, `-fno-stack-protector`, `-march=armv8.1-a` LSE atomics,
      LLD `--symbol-ordering-file=config/hot_order.txt` for 1,427 hot symbols, 127 `-O2` hot files,
      direct 16-byte COM `Object*` handles + fast `acD3D9CallBridge` + ThinLTO on `ac_d3d9`, 2 MB-aligned
      `MADV_HUGEPAGE` arena, `appCategory="game"` + Android ADPF):
      `recomp_resolve` and `__aarch64_ldadd4_acq_rel` eliminated from profile, `d3d9_bridge` 0.77 → 0.24 ms
      (−69%), L1 I-cache hit rate 99.7%, zero visual regressions verified by live Masyaf screenshot.
    - Verified on Odin 3: **60.0 fps** locked in menus/Animus/Present Room; **42.6–44.8 fps**
      (`22.2–23.4 ms`, `Present 0.1 ms`) in Masyaf village square at **3.07 GHz** (Odin 3 Standard
      power cap: `scaling_max_freq = 3072000`, `23.6B insns / 3 s`, `1.69 IPC`). Scaling to the
      Snapdragon 8 Elite's **4.32 GHz** Prime clock (Odin 3 High Performance mode) puts Masyaf at
      `~15.8–16.5 ms` (**60 fps**).
    - Tested and reverted as net regressions: 8-byte GPR padding in `recomp_cpu_t` (doubled LSU
      load/store uops vs `ldp`/`stp`) and `--lto-O3 -inline-threshold=500` on guest hot files
      (increased L1 I-cache/iTLB misses without reducing instruction count).
14. **Register-passing ABI, direct tail calls & async occlusion queries (0.4.7, verified on Odin 3)**:
    - Patch `0026` (`RECOMP_REG_ABI` + direct `RECOMP_TAIL` + XMM zero-idiom): passes all 8 x86
      GPRs in ARM64 `w0..w7` and returns them as a 2-vector HVA (`v0, v1`), converts 38,535
      lifted tail jumps to direct sibling branches, and drops false entry loads on `xorps`/`pxor`
      self-zeroing. Lifted DLL exports (`binkw32.dll`, `d3d9bridge.dll`) register separately via
      `tm_register_lifted_export` and dispatch via bit-0 tagged `ac_ic_cache` pointers; native
      `void(void)` shims go through a hidden 11-insn naked `ac_call_shim_reg` trampoline.
    - `simpleperf -g` callgraph on Odin 3 exposed a mid-frame synchronous GPU stall: `sub_00AA40B0`
      polled `IDirect3DQuery9::GetData(..., D3DGETDATA_FLUSH)` in a `SwitchToThread()` spin-loop,
      burning 7.45% of main-thread cycles in kernel `sched_yield` plus mid-frame GPU flushes.
      Polling `D3DQUERYTYPE_OCCLUSION` non-blocking (`flags = 0`, returning cached `Object::lastQuery`
      when `S_FALSE`; `AC_SYNC_QUERY=1` opts out), replacing unconditional `sched_yield()` in
      `SwitchToThread`/`Sleep(0)`/`tm_yield_hook` with waiter-aware `tm_machine_yield()`, and
      moving D3D9 COM thunks onto `RECOMP_REG_ABI` (`acD3D9CallBridgeReg`) cut kernel overhead on
      the main thread **8.10% → 0.85%** and removed `ac_call_shim_reg` (2.47% → <0.25%).
    - Verified on Odin 3 (clean settled run without `simpleperf`, live Masyaf screenshot verified):
      - Menus / Present Room / Animus: **60.0 fps** locked at **`1.6–1.8 ms`** `game+D3D`
        (`Present 14.9 ms`, 10× lower CPU load vs `16.6 ms` before).
      - Masyaf village square (105 NPCs, 1080p, `ShadowDistance=4`, 3.07 GHz Standard cap):
        **48.8–51.1 fps** (`19.4–20.3 ms`, `Present 0.1 ms`, **+57% FPS / −11.4 ms** vs 0.4.4;
        ~14.2 ms / locked 60 fps at 4.32 GHz High Performance).

## AC1 #12 — D3D9 float emulation (unreleased)

Host check with the prepared DXVK 1.9.2b Config parser and D3D9 default:
v0.5.6 and v0.5.7 wrote Strict (Auto, disabled). True enables emulation.
The v0.5.5 logs show a custom Turnip run at 2608×1200. The effect of
this change on the POCO F8 Ultra Animus scene is unverified.
