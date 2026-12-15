//! Clean-room on-device x86-32 -> ARM64/x86-64 Lazy JIT engine (`libacjit.a`).
//! Compiles PE32 functions lazily from the user's legally owned `AssassinsCreed_Dx9.exe`
//! and `binkw32.dll` directly in guest memory, persisting relocatable ARM64/x86-64 code
//! to an ASLR-safe on-device cache.

pub mod arena;
pub mod cache;
pub mod cpu;
pub mod decoder;
pub mod helpers;
pub mod lower;
pub mod lower_fp;
pub mod mmx;
pub mod sha256;
pub mod x87;

use crate::arena::{CodeTable, WxArena};
use crate::cache::{DiskCache, FLAG_EH_BODY};
use crate::cpu::{AcJitFn, RecompCpu};
use crate::decoder::MappedPe32;
use core::ffi::{c_char, CStr};
use std::collections::HashSet;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Mutex, OnceLock, RwLock};

extern "C" {
    /// Implemented in `runtime/src/core.c` when built with `-DAC_LAZY_JIT`.
    /// Returns 1 if `va` was handled by host (manual override, import shim, lifted export,
    /// or EH wrapper), writing the next VA into `*next_va`. Returns 0 if normal guest code.
    fn ac_jit_try_host(va: u32, expected_ret: u32, next_va: *mut u32) -> i32;
    fn ac_jit_is_eh_va(va: u32) -> i32;
    fn ac_jit_fatal_unresolved(va: u32, from: u32) -> !;
    fn tm_machine_held() -> i32;
    fn tm_machine_unlock();
    fn tm_machine_lock();
}

/// Releases the cooperative guest machine lock while Cranelift compiles and persists a
/// function so high-priority threads (like DARE audio) keep running smoothly during cold JIT.
struct MachineLockRelease {
    held: bool,
}
impl MachineLockRelease {
    fn acquire() -> Self {
        let held = unsafe { tm_machine_held() != 0 };
        if held {
            unsafe { tm_machine_unlock(); }
        }
        Self { held }
    }
}
impl Drop for MachineLockRelease {
    fn drop(&mut self) {
        if self.held {
            unsafe { tm_machine_lock(); }
        }
    }
}

struct JitEngine {
    images: RwLock<Vec<MappedPe32>>,
    eh_vas: RwLock<HashSet<u32>>,
    main_table: CodeTable,
    eh_body_table: CodeTable,
    arena: WxArena,
    compile_lock: Mutex<()>,
    cache: RwLock<Option<DiskCache>>,
    compiled_count: AtomicU64,
    cached_count: AtomicU64,
}

impl JitEngine {
    fn new() -> Self {
        Self {
            images: RwLock::new(Vec::new()),
            eh_vas: RwLock::new(HashSet::new()),
            main_table: CodeTable::new(),
            eh_body_table: CodeTable::new(),
            arena: WxArena::new(),
            compile_lock: Mutex::new(()),
            cache: RwLock::new(None),
            compiled_count: AtomicU64::new(0),
            cached_count: AtomicU64::new(0),
        }
    }

    fn is_eh(&self, va: u32) -> bool {
        if let Ok(set) = self.eh_vas.read() {
            if set.contains(&va) {
                return true;
            }
        }
        unsafe { ac_jit_is_eh_va(va) != 0 }
    }

    fn find_or_compile(&self, target: u32, eh_body: bool) -> Option<AcJitFn> {
        let table = if eh_body {
            &self.eh_body_table
        } else {
            &self.main_table
        };
        if let Some(f) = table.get(target) {
            return Some(f);
        }

        // Release the global machine lock BEFORE taking compile_lock so DARE audio and
        // other guest threads are never stalled during Cranelift codegen or disk writes.
        // CRITICAL: re-acquire tm_machine_lock() BEFORE WxArena::emit(), because emit()
        // temporarily mprotects the shared 4 KB code page RX -> RW -> RX; no other guest
        // thread may execute JIT code on that page while it is non-executable.
        let (patched, insn_count, reloc_count) = {
            let _ml_release = MachineLockRelease::acquire();
            let _guard = self.compile_lock.lock().unwrap();
            if let Some(f) = table.get(target) {
                return Some(f);
            }

            let imgs = self.images.read().unwrap();
            let pe = imgs.iter().find(|p| p.contains_code(target))?;

            let eh_set = self.eh_vas.read().unwrap();
            let decoded = match decoder::decode_function(pe, target, |va| eh_set.contains(&va)) {
                Ok(d) => d,
                Err(e) => {
                    eprintln!("ac_jit decode_err target=0x{target:08x} err={e}");
                    return None;
                }
            };
            drop(eh_set);
            drop(imgs);

            let compiled = match lower::compile_function(&decoded) {
                Ok(c) => c,
                Err(e) => {
                    eprintln!("ac_jit compile_err target=0x{target:08x} err={e}");
                    return None;
                }
            };

            if let Ok(cache_guard) = self.cache.read() {
                if let Some(ref dc) = *cache_guard {
                    let flags = if eh_body { FLAG_EH_BODY } else { 0 };
                    dc.append(target, flags, &compiled);
                }
            }

            let insn_count = decoded.instructions.len();
            let reloc_count = compiled.relocs.len();
            let mut patched = compiled.bytes;
            if let Err(e) = lower::patch_relocs(&mut patched, &compiled.relocs) {
                eprintln!("ac_jit reloc_err target=0x{target:08x} err={e}");
                return None;
            }
            (patched, insn_count, reloc_count)
        }; // drops compile_lock first, then re-acquires tm_machine_lock()

        if let Some(f) = table.get(target) {
            return Some(f);
        }

        let ptr = match self.arena.emit(&patched) {
            Ok(p) => p,
            Err(e) => {
                eprintln!("ac_jit arena_err target=0x{target:08x} err={e}");
                return None;
            }
        };

        let func: AcJitFn = unsafe { core::mem::transmute(ptr) };
        table.insert(target, func);
        let n = self.compiled_count.fetch_add(1, Ordering::Relaxed) + 1;
        if n <= 16 || (n & (n - 1)) == 0 {
            eprintln!(
                "ac_jit compiled count={n} target=0x{target:08x} insns={insn_count} bytes={} relocs={reloc_count}",
                patched.len()
            );
        }
        Some(func)
    }

    #[inline(always)]
    unsafe fn run_loop(&self, cpu: *mut RecompCpu, mem_base: usize, target_va: u32, expected_ret: u32, first_unwrapped: bool) {
        let mut va = target_va;
        let mut unwrap_once = first_unwrapped;

        while va != expected_ret {
            if unwrap_once {
                unwrap_once = false;
                if let Some(f) = self.find_or_compile(va, true) {
                    (*cpu).c_cur_func = va;
                    va = f(cpu, mem_base);
                    continue;
                }
                ac_jit_fatal_unresolved(va, (*cpu).c_cur_func);
            }

            // Ultra-fast probe-0 path for normal compiled guest functions (never holds EH/overrides/imports).
            if va < 0xFFE0_0000 {
                if let Some(f) = self.main_table.get(va) {
                    (*cpu).c_cur_func = va;
                    va = f(cpu, mem_base);
                    continue;
                }
            }

            // Check host overrides, imports (TM_SHIM_BASE / IAT), lifted DLL exports, and EH table.
            let mut next_va: u32 = 0;
            if ac_jit_try_host(va, expected_ret, &mut next_va) != 0 {
                va = next_va;
                continue;
            }

            // Normal guest code: compile lazily and insert into `main_table`.
            let is_eh = self.is_eh(va);
            if let Some(f) = self.find_or_compile(va, is_eh) {
                (*cpu).c_cur_func = va;
                va = f(cpu, mem_base);
                continue;
            }

            ac_jit_fatal_unresolved(va, (*cpu).c_cur_func);
        }
    }
}

static ENGINE: OnceLock<JitEngine> = OnceLock::new();

#[inline(always)]
fn engine() -> &'static JitEngine {
    if let Some(e) = ENGINE.get() {
        return e;
    }
    ENGINE.get_or_init(JitEngine::new)
}

pub(crate) fn main_table_slots_addr() -> u64 {
    engine().main_table.slots_ptr() as u64
}

/// Initialize the Lazy JIT engine with the main PE32 image (`AssassinsCreed_Dx9.exe`)
/// and optional persistent on-device cache directory.
#[no_mangle]
pub unsafe extern "C" fn ac_jit_init(
    cache_dir: *const c_char,
    exe_base: u32,
    exe_ptr: *const u8,
    exe_size: u32,
    eh_vas: *const u32,
    eh_count: u32,
) -> i32 {
    let eng = engine();
    if !eh_vas.is_null() && eh_count > 0 {
        let mut set = eng.eh_vas.write().unwrap();
        let slice = core::slice::from_raw_parts(eh_vas, eh_count as usize);
        for &va in slice {
            set.insert(va);
        }
    }

    if exe_ptr.is_null() || exe_size < 0x1000 {
        return -1;
    }

    let pe = MappedPe32::from_memory(exe_base, exe_ptr, exe_size as usize);
    let code_lo = pe.code_lo;
    let code_hi = pe.code_hi;
    {
        let mut imgs = eng.images.write().unwrap();
        imgs.clear();
        imgs.push(pe);
    }

    // Fingerprint first 4 MiB of the mapped image (fast, unique per build) for the cache key.
    let fp_len = (exe_size as usize).min(4 * 1024 * 1024);
    let fp_slice = core::slice::from_raw_parts(exe_ptr, fp_len);
    let sha16 = sha256::hex16(&sha256::sha256(fp_slice));

    if !cache_dir.is_null() {
        if let Ok(dir) = CStr::from_ptr(cache_dir).to_str() {
            let (dc, loaded) = DiskCache::open_and_load(
                dir,
                &sha16,
                exe_size as u64,
                &eng.arena,
                &eng.main_table,
                &eng.eh_body_table,
            );
            eng.cached_count.store(loaded, Ordering::Relaxed);
            *eng.cache.write().unwrap() = dc;
        }
    }

    eprintln!(
        "ac_jit_init base=0x{exe_base:08x} size=0x{exe_size:x} code=0x{code_lo:08x}..0x{code_hi:08x} sha16={sha16} cached={}",
        eng.cached_count.load(Ordering::Relaxed)
    );
    0
}

/// Register an additional PE32 image mapped into guest memory (e.g. `binkw32.dll` at `0x18000000`).
#[no_mangle]
pub unsafe extern "C" fn ac_jit_add_image(base: u32, ptr: *const u8, size: u32) -> i32 {
    if ptr.is_null() || size < 0x1000 {
        return -1;
    }
    let pe = MappedPe32::from_memory(base, ptr, size as usize);
    eprintln!(
        "ac_jit_add_image base=0x{base:08x} size=0x{size:x} code=0x{:08x}..0x{:08x}",
        pe.code_lo, pe.code_hi
    );
    engine().images.write().unwrap().push(pe);
    0
}

/// Main guest call trampoline invoked by both C runtime (`tm_call_guest_v`) and JIT `CALL` instructions.
#[no_mangle]
pub unsafe extern "C" fn ac_jit_call(
    cpu: *mut RecompCpu,
    mem_base: usize,
    target_va: u32,
    expected_ret: u32,
) {
    engine().run_loop(cpu, mem_base, target_va, expected_ret, false);
}

/// Run an EH-wrapped function body (or catch continuation) without re-triggering `tm_eh_wrap`.
#[no_mangle]
pub unsafe extern "C" fn ac_jit_run_unwrapped(
    cpu: *mut RecompCpu,
    mem_base: usize,
    target_va: u32,
    expected_ret: u32,
) {
    engine().run_loop(cpu, mem_base, target_va, expected_ret, true);
}

/// Query JIT statistics for live UI progress display.
#[no_mangle]
pub unsafe extern "C" fn ac_jit_stats(compiled_out: *mut u64, cached_out: *mut u64) {
    let eng = engine();
    if !compiled_out.is_null() {
        *compiled_out = eng.compiled_count.load(Ordering::Relaxed);
    }
    if !cached_out.is_null() {
        *cached_out = eng.cached_count.load(Ordering::Relaxed);
    }
}

/// Delete all persisted `acjit-v*.bin` cache files in `cache_dir`.
#[no_mangle]
pub unsafe extern "C" fn ac_jit_clear_cache(cache_dir: *const c_char) -> i32 {
    if cache_dir.is_null() {
        return 0;
    }
    let Ok(dir) = CStr::from_ptr(cache_dir).to_str() else {
        return 0;
    };
    DiskCache::clear_dir(dir) as i32
}
