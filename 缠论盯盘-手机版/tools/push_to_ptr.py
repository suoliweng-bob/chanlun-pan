#!/usr/bin/env python3
"""push_to_ptr.py - publish the delivery folder to a public git repo, so the
panel has ONE fixed URL to pull from.

Why: the panel can already pull tables over http (4.5.27), but the CDN we hand
files to returns a random short link every upload, so nothing can be pinned to
it. A public repo gives a stable raw URL instead:

    https://gitee.com/<user>/<repo>/raw/<branch>/ptr/latest.json
    https://raw.githubusercontent.com/<user>/<repo>/<branch>/ptr/latest.json

The panel's 15-minute tick then pulls it by itself - no push step, no "PC must
be online when the publisher runs" (the publish slots are 09:30 / 20:30 / 21:30,
and the 20:30 one only makes sense because production flips its snapshot at
19:59-20:04), no "PC has been off for three days so the folder is stale".

Layout it writes (one directory, flat, pointer lists relative names - which is
what PtrPull resolves against the pointer's own directory):
    ptr/latest.json
    ptr/<table>.json

History is kept at ONE commit on purpose (commit --amend + force push): each
publish rewrites the same commit, so the repo stays ~3MB forever instead of
growing 3MB a day. Fine for a public repo with no collaborators.

Usage:
  python3 tools/push_to_ptr.py --repo https://gitee.com/me/chanlun-ptr.git \
      --user me --token <private token> [--branch master] [--dry]

Token is only used in the push command line, never written into .git/config.
"""
import argparse
import json
import os
import shutil
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DIST = os.path.join(ROOT, 'dist', 'ptr')
# PC 端「检查更新」读的是仓库里的 pc/version.json（Serve 里硬编码了这个路径）。
# 正本放在这里，每次投递顺手带上，免得仓库里那份过期或被漏推。
VER_SRC = os.path.join(ROOT, 'pc_version.json')


def sh(cmd, cwd=None, check=True, as_list=False):
    p = subprocess.run(cmd, cwd=cwd, capture_output=True, text=True,
                       shell=isinstance(cmd, str))
    if check and p.returncode != 0:
        sys.stderr.write('FAILED: %s\n%s\n%s\n' % (cmd, p.stdout[-2000:], p.stderr[-2000:]))
        raise SystemExit(1)
    return p


def branch_of(repo_dir):
    p = sh(['git', 'rev-parse', '--abbrev-ref', 'HEAD'], cwd=repo_dir, check=False)
    b = p.stdout.strip()
    return b if b and b != 'HEAD' else 'master'


def push_url(repo, user, token):
    if not token:
        return repo
    # https://host/me/repo.git -> https://user:token@host/me/repo.git
    if not repo.startswith('https://'):
        sys.stderr.write('--token only works with an https repo url\n')
        raise SystemExit(2)
    rest = repo[len('https://'):]
    return 'https://%s:%s@%s' % (user, token, rest)


def raw_url(repo, branch, rel):
    b = repo.rstrip('/')
    if b.endswith('.git'):
        b = b[:-4]
    if 'gitee.com' in b:
        return '%s/raw/%s/%s' % (b, branch, rel)
    if 'github.com' in b:
        # raw.githubusercontent.com, NOT github.com/<u>/<r>/raw/<branch>/<path>.
        # The github.com form 302s to raw, and the JVM follows it with a fresh
        # connection that then stalls: measured 2026-12-09, every pull died with
        # "SocketTimeoutException: Read timed out" while the same file served
        # directly from raw answered in 0.26s. curl hides this because it
        # follows the redirect silently.
        path = b[len('https://github.com/'):]
        return 'https://raw.githubusercontent.com/%s/%s/%s' % (path, branch, rel)
    if 'gitlab.com' in b:
        return '%s/-/raw/%s/%s' % (b, branch, rel)
    return '%s/raw/%s/%s' % (b, branch, rel)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--repo', required=True, help='clean https clone url of the public repo')
    ap.add_argument('--user', default='', help='git user name for the push url')
    ap.add_argument('--token', default='', help='access token; only used on the push command line')
    ap.add_argument('--branch', default='', help='default: whatever the clone has, master if empty')
    ap.add_argument('--dir', default=os.path.expanduser('~/.chanlun-ptr-repo'))
    ap.add_argument('--msg', default='')
    ap.add_argument('--push-url', default='', help='git@... remote for push; default = repo')
    ap.add_argument('--dry', action='store_true')
    ap.add_argument('--no-verify', action='store_true')
    ap.add_argument('--ver', default=VER_SRC,
                    help='pc 版本文件正本，publish 成仓库里的 pc/version.json；默认 pc_version.json')
    a = ap.parse_args()

    if not os.path.isfile(os.path.join(DIST, 'latest.json')):
        sys.stderr.write('no dist/ptr/latest.json - run push_to_pc.py first\n')
        return 3
    ptr = json.load(open(os.path.join(DIST, 'latest.json')))
    tables = ptr.get('tables') or {}
    if not tables:
        sys.stderr.write('pointer has no tables\n')
        return 3
    asof = ptr.get('asof') or ''

    src_dir = a.dir
    if os.path.isdir(os.path.join(src_dir, '.git')):
        sh(['git', 'fetch', '--depth', '1', 'origin'], cwd=src_dir, check=False)
    else:
        print('clone %s' % a.repo)
        sh(['git', 'clone', '--depth', '1', a.repo, src_dir])
    branch = a.branch or branch_of(src_dir)

    # wipe the working tree (keep .git) so deleted tables don't linger
    for name in os.listdir(src_dir):
        if name == '.git':
            continue
        p = os.path.join(src_dir, name)
        shutil.rmtree(p) if os.path.isdir(p) else os.remove(p)

    # 4.19.3 起：仓库里除了 ptr/ 还要有 pc/version.json ——
    # PC 端 /api/update 硬编码读这个路径，缺了就回 http 404。
    # 注意上面刚把工作树清空了，这一份必须在清空之后写。
    ver = {}
    if os.path.isfile(a.ver):
        try:
            ver = json.load(open(a.ver, encoding='utf-8'))
        except Exception as e:
            sys.stderr.write('WARN: 版本文件不是合法 JSON，跳过：%s\n' % e)
            ver = {}
    else:
        sys.stderr.write('WARN: 没有版本文件 %s，本次不更新 pc/version.json\n' % a.ver)
    if ver.get('ver'):
        os.makedirs(os.path.join(src_dir, 'pc'), exist_ok=True)
        shutil.copy(a.ver, os.path.join(src_dir, 'pc', 'version.json'))

    out = os.path.join(src_dir, 'ptr')
    os.makedirs(out, exist_ok=True)
    copied = 0
    missing = []
    for name in tables:
        # dist/ptr only carries the files that changed today; on a "0 change"
        # day it holds the pointer alone. The tables themselves live in assets,
        # so fall back to them - same names, same bytes.
        s = os.path.join(DIST, name)
        if not os.path.isfile(s):
            s = os.path.join(ROOT, 'assets', name)
        if os.path.isfile(s):
            shutil.copy(s, os.path.join(out, name))
            copied += 1
        else:
            missing.append(name)
    shutil.copy(os.path.join(DIST, 'latest.json'), os.path.join(out, 'latest.json'))
    print('staged %d/%d tables, asof=%s, ver=%s%s' % (
        copied, len(tables), asof, (ver.get('ver') or '-'),
        ('  MISSING: ' + ', '.join(missing[:5])) if missing else ''))

    if a.dry:
        print('dry: would commit to %s (branch %s)' % (src_dir, branch))
        return 0

    sh(['git', 'add', '-A'], cwd=src_dir)
    msg = a.msg or ('ptr asof=%s tables=%d ver=%s' % (asof, copied, ver.get('ver') or '-'))
    has_head = sh(['git', 'rev-parse', 'HEAD'], cwd=src_dir, check=False).returncode == 0
    dirty = bool(sh(['git', 'status', '--porcelain'], cwd=src_dir).stdout.strip())
    if has_head and not dirty:
        print('nothing changed, skip push')
        return 0
    if has_head:
        sh(['git', 'commit', '--amend', '-m', msg], cwd=src_dir)
    else:
        sh(['git', 'commit', '-m', msg], cwd=src_dir)

    url = a.push_url or push_url(a.repo, a.user, a.token)
    # keep the token out of .git/config: push to an explicit url
    sh(['git', 'push', '--force', url, 'HEAD:refs/heads/%s' % branch], cwd=src_dir)
    print('pushed to %s (branch %s)' % (a.repo, branch))

    if not a.no_verify:
        u = raw_url(a.repo, branch, 'ptr/latest.json')
        print('verify %s' % u)
        p = sh(['curl', '-sS', '--max-time', '20', '-o', '/dev/null',
                '-w', '%{http_code}', u], check=False)
        print('raw latest.json -> HTTP %s' % p.stdout.strip())
        if ver.get('ver'):
            v = raw_url(a.repo, branch, 'pc/version.json')
            p2 = sh(['curl', '-sS', '--max-time', '20', '-o', '/dev/null',
                     '-w', '%{http_code}', v], check=False)
            print('raw pc/version.json -> HTTP %s' % p2.stdout.strip())
        print('PC: put this one line in data/ptr_url.txt ->  %s' % u)
    return 0


if __name__ == '__main__':
    sys.exit(main())
