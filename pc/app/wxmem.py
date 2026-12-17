"""
Windows 下从微信进程内存里取出数据库密钥。

原理：SQLCipher 库解密只需要 32 字节原始密钥，它就在微信进程的堆上。
    1. 遍历微信进程可读内存区域；
    2. 用 numpy 快速筛出「像随机密钥」的 32 字节窗口
       （没有长零串、可打印字符比例落在随机区间）；
    3. 用数据库第 1 页的 HMAC 逐个校验，命中即为真密钥。

不依赖任何版本的硬编码偏移，微信升级后一般仍可用。
"""

import ctypes
import os
import struct
import sys

if sys.platform != "win32":
    raise RuntimeError("wxmem 只能在 Windows 上运行")

from ctypes import wintypes

kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)

PROCESS_VM_READ = 0x0010
PROCESS_QUERY_INFORMATION = 0x0400
MEM_COMMIT = 0x1000
PAGE_GUARD = 0x100
PAGE_NOACCESS = 0x01
READABLE = (0x02, 0x04, 0x08, 0x20, 0x40, 0x80)  # READONLY/READWRITE/WRITECOPY/EXECUTE_*

TH32CS_SNAPPROCESS = 0x00000002
MAX_PATH = 260


class PROCESSENTRY32(ctypes.Structure):
    _fields_ = [
        ("dwSize", wintypes.DWORD),
        ("cntUsage", wintypes.DWORD),
        ("th32ProcessID", wintypes.DWORD),
        ("th32DefaultHeapID", ctypes.POINTER(ctypes.c_ulong)),
        ("th32ModuleID", wintypes.DWORD),
        ("cntThreads", wintypes.DWORD),
        ("th32ParentProcessID", wintypes.DWORD),
        ("pcPriClassBase", ctypes.c_long),
        ("dwFlags", wintypes.DWORD),
        ("szExeFile", ctypes.c_char * MAX_PATH),
    ]


class MEMORY_BASIC_INFORMATION(ctypes.Structure):
    _fields_ = [
        ("BaseAddress", ctypes.c_void_p),
        ("AllocationBase", ctypes.c_void_p),
        ("AllocationProtect", wintypes.DWORD),
        ("RegionSize", ctypes.c_size_t),
        ("State", wintypes.DWORD),
        ("Protect", wintypes.DWORD),
        ("Type", wintypes.DWORD),
    ]


def find_pids(names=("WeChat.exe", "Weixin.exe", "WeChatAppEx.exe")):
    """按进程名找 PID，返回 [(pid, name)]"""
    snap = kernel32.CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0)
    if snap == -1:
        return []
    entry = PROCESSENTRY32()
    entry.dwSize = ctypes.sizeof(PROCESSENTRY32)
    out = []
    lower = {n.lower() for n in names}
    ok = kernel32.Process32First(snap, ctypes.byref(entry))
    while ok:
        name = entry.szExeFile.decode("mbcs", "ignore")
        if name.lower() in lower:
            out.append((int(entry.th32ProcessID), name))
        ok = kernel32.Process32Next(snap, ctypes.byref(entry))
    kernel32.CloseHandle(snap)
    return out


def _regions(hproc):
    """枚举可读的已提交内存区域"""
    mbi = MEMORY_BASIC_INFORMATION()
    addr = 0
    limit = 0x7FFFFFFFFFFF
    while addr < limit:
        got = kernel32.VirtualQueryEx(hproc, ctypes.c_void_p(addr), ctypes.byref(mbi), ctypes.sizeof(mbi))
        if not got:
            break
        base = mbi.BaseAddress or 0
        size = int(mbi.RegionSize or 0)
        if size <= 0:
            break
        if mbi.State == MEM_COMMIT and mbi.Protect in READABLE and not (mbi.Protect & PAGE_GUARD):
            yield base, size
        addr = base + size


def _read(hproc, addr, size):
    buf = ctypes.create_string_buffer(size)
    n = ctypes.c_size_t(0)
    ok = kernel32.ReadProcessMemory(hproc, ctypes.c_void_p(addr), buf, size, ctypes.byref(n))
    if not ok:
        return b""
    return buf.raw[: n.value]


def _candidates(blob):
    """从一段内存里筛出可能的 32 字节密钥"""
    try:
        import numpy as np
    except ImportError:
        return _candidates_py(blob)

    a = np.frombuffer(blob, dtype=np.uint8)
    n = len(a) - 32 + 1
    if n <= 0:
        return []

    zeros = (a == 0).astype(np.int32)
    printable = ((a >= 0x20) & (a <= 0x7E)).astype(np.int32)
    cz = np.concatenate(([0], np.cumsum(zeros)))
    cp = np.concatenate(([0], np.cumsum(printable)))

    zero_cnt = cz[32:32 + n] - cz[:n]
    pr_cnt = cp[32:32 + n] - cp[:n]

    # 随机 32 字节：零字节期望 0.125 个，可打印期望约 12 个
    mask = (zero_cnt <= 4) & (pr_cnt >= 5) & (pr_cnt <= 22)
    idx = np.nonzero(mask)[0]
    return [blob[i:i + 32] for i in idx.tolist()]


def _candidates_py(blob):
    out = []
    for i in range(0, len(blob) - 32, 4):
        w = blob[i:i + 32]
        z = w.count(0)
        if z > 4:
            continue
        pr = sum(1 for b in w if 0x20 <= b <= 0x7E)
        if 5 <= pr <= 22:
            out.append(w)
    return out


def extract_key(db_path, log=print, max_bytes=6 * 1024 ** 3):
    """
    扫描微信进程，返回 (key_bytes, pid) 或 (None, None)
    """
    import cipher

    salt = cipher.read_salt(db_path)
    with open(db_path, "rb") as f:
        page1 = f.read(max(p.page_size for p in cipher.PARAM_SETS))
    if len(page1) < 4096:
        raise ValueError("数据库文件太小，不像微信消息库")

    procs = find_pids()
    if not procs:
        raise RuntimeError("没找到微信进程，请先把微信登录并保持运行")

    for pid, name in procs:
        hproc = kernel32.OpenProcess(PROCESS_QUERY_INFORMATION | PROCESS_VM_READ, False, pid)
        if not hproc:
            log("  [跳过] %s(pid=%d) 打不开，可能需要管理员权限" % (name, pid))
            continue
        log("  扫描 %s (pid=%d) …" % (name, pid))
        scanned = 0
        tried = 0
        try:
            for base, size in _regions(hproc):
                if size > 64 * 1024 * 1024:
                    step = 32 * 1024 * 1024
                    chunks = [(base + o, min(step + 64, size - o)) for o in range(0, size, step)]
                else:
                    chunks = [(base, size)]

                for addr, length in chunks:
                    if length <= 0:
                        continue
                    blob = _read(hproc, addr, length)
                    if not blob:
                        continue
                    scanned += len(blob)
                    for cand in _candidates(blob):
                        tried += 1
                        ps = cipher.probe_from_page(page1, salt, cand)
                        if ps is not None:
                            log("  命中：偏移 0x%X，参数 %s" % (addr, ps.label))
                            return cand, pid
                    if scanned > max_bytes:
                        log("  已扫描 %.1f GB，未命中" % (scanned / 1024 ** 3))
                        break
        finally:
            kernel32.CloseHandle(hproc)

        log("  %s 扫完 %.0f MB，试了 %d 个候选" % (name, scanned / 1024 ** 2, tried))

    return None, None
