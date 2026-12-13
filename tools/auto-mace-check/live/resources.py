"""Built by Olivia — https://discord.gg/TuYdwURgMH
Passive Windows memory/CPU counters, sampled outside the game threads.
"""
import ctypes
from ctypes import wintypes
import json
import pathlib
import threading
import time


class MemoryStatus(ctypes.Structure):
    _fields_ = [('length', wintypes.DWORD), ('load', wintypes.DWORD)] + [
        (name, ctypes.c_ulonglong) for name in ('total', 'available', 'page_total', 'page_available',
                                               'virtual_total', 'virtual_available', 'extended')]


class ProcessMemory(ctypes.Structure):
    _fields_ = [('size', wintypes.DWORD), ('page_faults', wintypes.DWORD)] + [
        (name, ctypes.c_size_t) for name in ('peak_working_set', 'working_set', 'quota_peak_paged',
                                           'quota_paged', 'quota_peak_nonpaged', 'quota_nonpaged',
                                           'pagefile', 'peak_pagefile', 'private')]


class ResourceMonitor:
    def __init__(self, output, server_pid):
        self.output = pathlib.Path(output)
        self.server_pid = server_pid
        self.stop = threading.Event()
        self.thread = threading.Thread(target=self.sample, name='mace-passive-resources', daemon=True)
        self.thread.start()

    def sample(self):
        kernel = ctypes.WinDLL('kernel32', use_last_error=True)
        psapi = ctypes.WinDLL('psapi', use_last_error=True)
        kernel.OpenProcess.argtypes = [wintypes.DWORD, wintypes.BOOL, wintypes.DWORD]
        kernel.OpenProcess.restype = wintypes.HANDLE
        kernel.CloseHandle.argtypes = [wintypes.HANDLE]
        psapi.GetProcessMemoryInfo.argtypes = [wintypes.HANDLE, ctypes.POINTER(ProcessMemory), wintypes.DWORD]
        kernel.GetProcessTimes.argtypes = [wintypes.HANDLE] + [ctypes.POINTER(wintypes.FILETIME)] * 4
        handles = {}
        try:
            with (self.output / 'resources.jsonl').open('x', encoding='utf8') as destination:
                while not self.stop.is_set():
                    memory = MemoryStatus()
                    memory.length = ctypes.sizeof(memory)
                    if not kernel.GlobalMemoryStatusEx(ctypes.byref(memory)):
                        raise ctypes.WinError(ctypes.get_last_error())
                    pids = {'server': self.server_pid}
                    for role in ('attacker', 'target'):
                        runtime = self.output / role / 'runtime.txt'
                        if runtime.exists():
                            properties = dict(line.split('=', 1) for line in runtime.read_text().splitlines() if '=' in line)
                            pids[role] = int(properties['pid'])
                    row = {'nanos': time.perf_counter_ns(), 'unix_ns': time.time_ns(),
                           'available_bytes': memory.available, 'memory_load_percent': memory.load,
                           'processes': {}}
                    for role, pid in pids.items():
                        if pid not in handles:
                            handles[pid] = kernel.OpenProcess(0x410, False, pid)
                        handle = handles[pid]
                        counters = ProcessMemory()
                        counters.size = ctypes.sizeof(counters)
                        if not handle or not psapi.GetProcessMemoryInfo(handle, ctypes.byref(counters), counters.size):
                            row['processes'][role] = {'pid': pid, 'unavailable': True}
                            continue
                        stamps = [wintypes.FILETIME() for _ in range(4)]
                        times_ok = kernel.GetProcessTimes(handle, *(ctypes.byref(stamp) for stamp in stamps))
                        cpu = sum((stamp.dwHighDateTime << 32) | stamp.dwLowDateTime for stamp in stamps[2:]) * 100 if times_ok else None
                        row['processes'][role] = {'pid': pid, 'working_set': counters.working_set,
                                                  'private_bytes': counters.private, 'page_faults': counters.page_faults,
                                                  'cpu_nanos': cpu}
                    destination.write(json.dumps(row) + '\n')
                    destination.flush()
                    self.stop.wait(1)
        except Exception as failure:
            (self.output / 'resources-error.txt').write_text(repr(failure), encoding='utf8')
        finally:
            for handle in handles.values():
                if handle:
                    kernel.CloseHandle(handle)

    def close(self):
        self.stop.set()
        self.thread.join(5)
        if self.thread.is_alive():
            raise RuntimeError('Passive resource monitor did not stop')
