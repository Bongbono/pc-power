"""화면에 쓰는 모든 글이 번역 파일에 있는지, 쓰지 않는 번역이나 빠진 자리표시가 없는지 확인한다. --list는 빠진 글만 적는다."""
import glob, os, re, sys
os.chdir(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
files = glob.glob("windows/*.cs") + glob.glob("android/app/src/main/kotlin/**/*.kt", recursive=True)
core = glob.glob("android/core/src/main/kotlin/**/*.kt", recursive=True)
text = r'"((?:[^"\\]|\\.)*)"'
keys = {}
for f in files:
    s = open(f, encoding="utf-8").read()
    for k in re.findall(r"\b[LK]\(" + text, s): keys.setdefault(k.replace('\\"', '"'), f)
    for n, line in enumerate(s.split("\n"), 1):  # L로 감싸는 것을 잊은 글
        if re.match(r"\s*(//|\*|/\*)", line) or "Util.Log(" in line or "Regex(" in line or "CryptographicException(" in line or "WebException(" in line or "Forged(" in line or "said ==" in line or "said.Replace" in line or "Silent(" in line or "InvalidOperationException(\"" in line or 'last = "' in line or "@Suppress" in line or "LanguageLabel" in line or "form(\"" in line or "static string Plain(" in line or "fun label(language" in line: continue
        code = re.sub(r"\b[LK]\(" + text, "", line)
        code = code[:len(re.sub(text, lambda m: "x" * len(m.group()), code).split("//")[0])]
        for m in re.findall(text, code):
            if re.search("[가-힣]", m): print("L이 없음", f, n, m); sys.exitcode = 1; keys["!" + m] = f
# 통신 부분의 오류는 화면에서 바꾼다. 콜론 뒤는 바뀌는 내용이다.
for f in core:
    for k in re.findall(r"(?:IOException|require\([^)]*\) \{ |RelaySilent[^\n]*IOException)\(?" + text, open(f, encoding="utf-8").read()): 
        if f.endswith("Release.kt"): continue  # 앱이 한 가지 안내로 바꿔 보여 준다.
        keys.setdefault(k.split(": $")[0], f)
# AI를 연결할 때 브라우저에 보이는 글
for f in core:
    for k in re.findall(r"\bt\(" + text, open(f, encoding="utf-8").read()): keys.setdefault(k, f)
bad = any(k.startswith("!") for k in keys)
for path in glob.glob("i18n/*.tsv"):
    table = dict(l.rstrip("\n").split("\t") for l in open(path, encoding="utf-8") if "\t" in l)
    every = [l.split("\t")[0] for l in open(path, encoding="utf-8") if "\t" in l]
    for k in {k for k in every if every.count(k) > 1}: print("두 번 있음", path, k); bad = True  # 프로그램이 켜지지 않는다.
    missing = [k for k in keys if k not in table and not k.startswith("!")]
    if "--list" in sys.argv: print("\n".join(missing)); continue
    for k in missing: print("번역 없음", path, k)
    for k in table:
        if k not in keys: print("쓰지 않는 번역", path, k)
        if sorted(re.findall(r"\{\d\}", k)) != sorted(re.findall(r"\{\d\}", table[k])): print("자리표시가 다름", path, k); bad = True
    bad |= bool(missing) or any(k not in keys for k in table)
    print(path, len(table), "문장", "확인 필요" if bad else "모두 있음")
sys.exit(bad)
