"""
微信 PC 记录导出工具 — 命令行入口

不联网、不上传，全部在本机完成。
"""

import argparse
import collections
import os
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
sys.path.insert(0, HERE)

VERSION = "1.1.0"

try:
    sys.stdout.reconfigure(errors="replace")
except Exception:
    pass


def banner():
    print("=" * 58)
    print("  微信记录导出工具  v%s   （本机运行 · 不联网）" % VERSION)
    print("=" * 58)


def pause():
    try:
        input("\n按回车继续…")
    except Exception:
        pass


# ---------------------------------------------------------------------------
# 解密
# ---------------------------------------------------------------------------

def decrypt_one(db_path, key, workdir, log=print):
    import cipher
    import wxdb

    ps = cipher.probe(db_path, key)
    if ps is None:
        raise RuntimeError("密钥校验失败：这个密钥打不开 %s" % os.path.basename(db_path))

    os.makedirs(workdir, exist_ok=True)
    base = os.path.splitext(os.path.basename(db_path))[0]
    out = os.path.join(workdir, base + ".plain.db")
    t0 = time.time()
    pages = cipher.decrypt_file(db_path, out, key, ps)
    if not cipher.inspect_plain(out):
        raise RuntimeError("解密产物校验失败，可能参数不匹配")

    msgs = list(wxdb.iter_messages(out, log=log, origin=db_path))
    log("  %s → %d 页，%d 条消息，用时 %.1fs" % (os.path.basename(db_path), pages, len(msgs), time.time() - t0))
    return out, msgs, ps


def key_from_memory(any_db, log=print):
    import wxmem

    key, pid = wxmem.extract_key(any_db, log=log)
    if not key:
        raise RuntimeError("没能在微信内存里找到密钥")
    return key


# ---------------------------------------------------------------------------
# 导出
# ---------------------------------------------------------------------------

def export_all(msgs, outdir, formats, split=False, log=print):
    import exporter

    made = []
    by_chat = collections.OrderedDict()
    for m in msgs:
        by_chat.setdefault(m["chat"], []).append(m)

    for fmt in formats:
        fn = exporter.EXPORTERS.get(fmt)
        if not fn:
            continue
        try:
            made.append(fn(msgs, outdir, None))
        except Exception as e:
            log("  [%s] 全部记录导出失败：%s" % (fmt, e))

    if split:
        for chat, items in by_chat.items():
            for fmt in formats:
                fn = exporter.EXPORTERS.get(fmt)
                if not fn:
                    continue
                try:
                    made.append(fn(items, os.path.join(outdir, "分会话"), chat))
                except Exception:
                    pass

    return made


# ---------------------------------------------------------------------------
# 交互流程
# ---------------------------------------------------------------------------

def interactive():
    import cipher
    import wxdb

    banner()
    while True:
        print("\n请选择：")
        print("  1) 一键导出（自动找库 + 从微信内存取密钥 + 解密 + 导出）")
        print("  2) 指定数据库文件导出（自动取密钥）")
        print("  3) 手动输入密钥后导出")
        print("  4) 只扫描，看看能找到哪些库")
        print("  5) 自检（验证解密模块）")
        print("  0) 退出")
        try:
            choice = input("\n输入序号: ").strip()
        except Exception:
            return

        if choice == "0":
            return
        if choice == "5":
            print("\n运行自检…")
            ok = cipher.selftest()
            print("结果：", "通过" if ok else "失败")
            pause()
            continue
        if choice == "4":
            dbs = wxdb.discover_dbs()
            if not dbs:
                print("没找到库。请确认微信已登录，且聊天记录在本机。")
            for p, size in dbs[:20]:
                print("  %8.1f MB  %s" % (size / 1024 / 1024, p))
            pause()
            continue

        if choice == "1":
            dbs = wxdb.discover_dbs()
            if not dbs:
                print("没找到消息库。")
                pause()
                continue
            print("\n找到 %d 个候选库，最大的是：" % len(dbs))
            for p, size in dbs[:5]:
                print("  %8.1f MB  %s" % (size / 1024 / 1024, p))
            target = dbs[0][0]
            run_pipeline(target)

        elif choice == "2":
            p = input("数据库路径或文件夹: ").strip().strip('"').strip("'")
            if os.path.isdir(p):
                found = wxdb.dbs_in(p)
                if not found:
                    print("这个文件夹里没找到 .db")
                    pause()
                    continue
                print("\n找到 %d 个 .db，先用最大的消息库：" % len(found))
                for q, size in found[:8]:
                    print("  %8.1f MB  %s" % (size / 1024 / 1024, q))
                run_pipeline(found[0][0])
                continue
            if os.path.isfile(p):
                run_pipeline(p)
            else:
                print("文件不存在")

        elif choice == "3":
            p = input("数据库路径: ").strip().strip('"')
            h = input("密钥（64 位十六进制）: ").strip()
            try:
                key = bytes.fromhex(h)
            except Exception:
                print("密钥格式不对")
                pause()
                continue
            run_pipeline(p, key)
        else:
            continue


def run_pipeline(db_path, key=None):
    import wxdb

    print("\n[1/3] 取密钥")
    if key is None:
        key = key_from_memory(db_path)
    print("  密钥: %s…%s" % (key.hex()[:8], key.hex()[-8:]))

    print("\n[2/3] 解密并解析")
    work = os.path.join(ROOT, "work")
    shards = wxdb.sibling_shards(db_path)
    if len(shards) > 1:
        print("  同一目录还有分片，一起处理：共 %d 个库" % len(shards))
    msgs = []
    for i, one in enumerate(shards, 1):
        try:
            if len(shards) > 1:
                print("  [%d/%d] %s" % (i, len(shards), os.path.basename(one)))
            plain, part, ps = decrypt_one(one, key, work)
            msgs.extend(part)
        except Exception as e:
            print("   跳过：%s" % e)
    if not msgs:
        print("  没有解析到消息，可能是空的库或结构不支持")
        pause()
        return

    chats = collections.Counter(m["chat"] for m in msgs)
    print("  共 %d 条消息，%d 个会话" % (len(msgs), len(chats)))
    for name, n in chats.most_common(8):
        print("    %5d  %s" % (n, name))
    if len(chats) > 8:
        print("    … 还有 %d 个会话" % (len(chats) - 8))

    print("\n[3/3] 导出")
    print("  可选格式：html  json  csv  xlsx  pdf")
    fmt_raw = input("  要哪些（空格分隔，直接回车=html json csv）：").strip()
    formats = fmt_raw.split() if fmt_raw else ["html", "json", "csv"]
    split = input("  是否按会话拆成单独文件？(y/N): ").strip().lower() == "y"

    outdir = os.path.join(ROOT, "导出", time.strftime("%Y%m%d-%H%M%S"))
    made = export_all(msgs, outdir, formats, split)
    print("\n完成，共生成 %d 个文件：" % len(made))
    for p in made[:20]:
        print("  ", p)
    if len(made) > 20:
        print("   …")
    print("\n目录：", outdir)
    pause()


# ---------------------------------------------------------------------------

def main():
    ap = argparse.ArgumentParser(description="微信 PC 记录导出工具 v" + VERSION)
    ap.add_argument("--db", help="消息库路径")
    ap.add_argument("--key", help="十六进制密钥")
    ap.add_argument("--out", default=os.path.join(ROOT, "导出"), help="导出目录")
    ap.add_argument("--formats", default="html,json,csv", help="html,json,csv,xlsx,pdf")
    ap.add_argument("--split", action="store_true", help="按会话拆分文件")
    ap.add_argument("--selftest", action="store_true", help="运行自检")
    ap.add_argument("--scan", action="store_true", help="只扫描数据库")
    args = ap.parse_args()

    if args.selftest:
        import cipher
        banner()
        ok = cipher.selftest()
        print("自检结果：", "通过" if ok else "失败")
        return 0 if ok else 1

    if args.scan:
        import wxdb
        for p, size in wxdb.discover_dbs():
            print("%8.1f MB  %s" % (size / 1024 / 1024, p))
        return 0

    if not args.db:
        interactive()
        return 0

    key = bytes.fromhex(args.key) if args.key else None
    banner()
    if key is None:
        key = key_from_memory(args.db)
    import wxdb
    msgs = []
    for one in wxdb.sibling_shards(args.db):
        try:
            plain, part, ps = decrypt_one(one, key, os.path.join(ROOT, "work"))
            msgs.extend(part)
        except Exception as e:
            print("  跳过 %s：%s" % (os.path.basename(one), e))
    formats = [f.strip() for f in args.formats.split(",") if f.strip()]
    made = export_all(msgs, args.out, formats, args.split)
    print("生成 %d 个文件：" % len(made))
    for p in made:
        print("  ", p)
    return 0


if __name__ == "__main__":
    sys.exit(main())
