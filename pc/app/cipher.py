"""
SQLCipher 数据库页解密。

微信 PC 端的 .db 都是 SQLCipher 加密的整页密文，每页布局：
    [ 密文载荷 ][ IV(16) ][ HMAC(20/32/64) ][ 填充 ]
存储长度 = page_size，末尾 reserve 字节为 IV + HMAC(+填充)。

本模块不依赖 sqlcipher 二进制，直接按页解出标准 SQLite 文件，
再用 Python 自带的 sqlite3 打开，免去 DLL 依赖与版本冲突。
"""

import hashlib
import hmac
import os
from collections import namedtuple

MAC_LEN = {"sha1": 20, "sha256": 32, "sha512": 64}

ParamSet = namedtuple("ParamSet", "page_size reserve hmac_name label")

PARAM_SETS = [
    ParamSet(4096, 48, "sha1", "SQLCipher3 · HMAC-SHA1 · 预留48"),
    ParamSet(4096, 80, "sha512", "SQLCipher4 · HMAC-SHA512 · 预留80"),
    ParamSet(4096, 48, "sha256", "HMAC-SHA256 · 预留48"),
    ParamSet(1024, 48, "sha1", "页1024 · HMAC-SHA1 · 预留48"),
    ParamSet(4096, 80, "sha256", "HMAC-SHA256 · 预留80"),
]


def hmac_key(key: bytes, salt: bytes) -> bytes:
    """SQLCipher 的 HMAC 密钥：PBKDF2(rawkey, salt, 2 轮)"""
    return hashlib.pbkdf2_hmac("sha512", key[:32], salt, 2, 32)


def read_salt(path: str) -> bytes:
    with open(path, "rb") as f:
        return f.read(16)


def verify_page1(key: bytes, salt: bytes, page1: bytes, ps: ParamSet) -> bool:
    """用第 1 页的 HMAC 校验「密钥 + 参数」是否正确"""
    if len(page1) < ps.page_size:
        return False
    body_end = ps.page_size - ps.reserve
    payload = page1[16:body_end]
    want = page1[body_end + 16: body_end + 16 + MAC_LEN[ps.hmac_name]]
    if len(want) < MAC_LEN[ps.hmac_name]:
        return False
    hk = hmac_key(key, salt)
    got = hmac.new(hk, payload, getattr(hashlib, ps.hmac_name)).digest()
    return hmac.compare_digest(got, want)


def probe_from_page(page1: bytes, salt: bytes, key: bytes):
    """已把首页读进内存时用这个，省掉反复读盘"""
    for ps in PARAM_SETS:
        try:
            if verify_page1(key, salt, page1[: ps.page_size], ps):
                return ps
        except Exception:
            continue
    return None


def probe(path: str, key: bytes):
    """已知密钥时自动判定参数集"""
    salt = read_salt(path)
    need = max(p.page_size for p in PARAM_SETS)
    with open(path, "rb") as f:
        head = f.read(need)
    return probe_from_page(head, salt, key)


def fast_check(path: str, key: bytes):
    """内存扫描时的高频校验入口，命中即返回参数集"""
    return probe(path, key)


def decrypt_file(src: str, dst: str, key: bytes, ps: ParamSet) -> int:
    """逐页解密，产出可被 sqlite3 直接打开的文件；返回页数"""
    from Crypto.Cipher import AES

    aes_key = key[:32]
    size = os.path.getsize(src)
    pages = size // ps.page_size
    if pages == 0:
        raise ValueError("文件不足一页，可能不是 SQLCipher 库")

    payload_len = ps.page_size - ps.reserve
    pad = b"\x00" * ps.reserve

    with open(src, "rb") as f, open(dst, "wb") as out:
        salt = f.read(16)

        n1 = payload_len - 16
        body = f.read(n1)
        iv = f.read(16)
        if len(body) < n1 or len(iv) < 16:
            raise ValueError("第 1 页数据不完整")
        dec = AES.new(aes_key, AES.MODE_CBC, iv).decrypt(body)
        # 明文第 1 页头 16 字节是固定幻数，salt 只存在于密文文件里
        f.read(ps.reserve - 16)  # 跳过本页剩余的 HMAC 与填充，对齐到下一页
        page0 = bytearray(b"SQLite format 3\x00" + dec + pad)
        # 第 20 字节告诉 SQLite 每页末尾预留了多少字节，不写回去会报 malformed
        if page0[20] == 0:
            page0[20] = ps.reserve
        out.write(bytes(page0))

        for _ in range(1, pages):
            page = f.read(ps.page_size)
            if len(page) < ps.page_size:
                page += b"\x00" * (ps.page_size - len(page))
            body = page[:payload_len]
            iv = page[payload_len: payload_len + 16]
            dec = AES.new(aes_key, AES.MODE_CBC, iv).decrypt(body)
            out.write(dec + pad)
    return pages


def inspect_plain(path: str) -> bool:
    """解密结果是否为可用的 SQLite 文件"""
    try:
        with open(path, "rb") as f:
            head = f.read(16)
        if not head.startswith(b"SQLite format 3\x00"):
            return False
        import sqlite3

        con = sqlite3.connect("file:%s?mode=ro" % path, uri=True)
        con.execute("SELECT count(*) FROM sqlite_master").fetchone()
        con.close()
        return True
    except Exception:
        return False


# ---------------------------------------------------------------------------
# 自检：造一个 SQLCipher 格式的库，再用本模块解回来
# ---------------------------------------------------------------------------

def selftest(verbose=True) -> bool:
    import sqlite3
    import tempfile
    from Crypto.Cipher import AES

    tmp = tempfile.mkdtemp(prefix="wxkit-")
    plain = os.path.join(tmp, "plain.db")
    enc = os.path.join(tmp, "enc.db")
    dec = os.path.join(tmp, "dec.db")

    con = sqlite3.connect(plain)
    con.execute("PRAGMA page_size=4096")
    con.execute("CREATE TABLE t(a TEXT, b INTEGER)")
    con.executemany("INSERT INTO t VALUES(?,?)", [("测试%d" % i, i) for i in range(300)])
    con.commit()
    con.close()

    # 把页尾预留 48 字节这件事写进库头再 VACUUM，得到和真实 SQLCipher 库同构的明文
    ps = PARAM_SETS[0]
    _d = bytearray(open(plain, "rb").read())
    _d[20] = ps.reserve
    open(plain, "wb").write(bytes(_d))
    con = sqlite3.connect(plain)
    con.execute("VACUUM")
    con.close()

    key = bytes(range(32))
    raw = open(plain, "rb").read()
    if len(raw) % ps.page_size:
        raw += b"\x00" * (ps.page_size - len(raw) % ps.page_size)

    pages = len(raw) // ps.page_size
    salt = os.urandom(16)
    hk = hmac_key(key, salt)
    payload_len = ps.page_size - ps.reserve
    pad = b"\x00" * (ps.reserve - 36)

    out = bytearray()
    for i in range(pages):
        page = raw[i * ps.page_size:(i + 1) * ps.page_size]
        if i == 0:
            body = page[16:payload_len]
        else:
            body = page[:payload_len]
        iv = os.urandom(16)
        enc_body = AES.new(key, AES.MODE_CBC, iv).encrypt(body)
        mac = hmac.new(hk, enc_body, hashlib.sha1).digest()
        out += (salt if i == 0 else b"") + enc_body + iv + mac + pad
    open(enc, "wb").write(bytes(out))

    ok_salt = read_salt(enc) == salt
    found = probe(enc, key)
    ok_probe = found is not None
    decrypt_file(enc, dec, key, found or ps)
    ok_open = inspect_plain(dec)

    rows = None
    if ok_open:
        con = sqlite3.connect("file:%s?mode=ro" % dec, uri=True)
        rows = con.execute("SELECT count(*), sum(b) FROM t").fetchone()
        con.close()
    ok_rows = rows == (300, sum(range(300)))

    if verbose:
        print("  salt 还原   :", "OK" if ok_salt else "FAIL")
        print("  参数探测    :", "OK" if ok_probe else "FAIL", found.label if found else "")
        print("  产物可打开  :", "OK" if ok_open else "FAIL")
        print("  数据一致    :", "OK" if ok_rows else "FAIL", rows)

    return all([ok_salt, ok_probe, ok_open, ok_rows])
