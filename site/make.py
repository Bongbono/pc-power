"""설치 페이지(wakeridge.github.io)를 만든다. 새 버전을 내면 R의 버전을 고쳐 다시 돌리고, 이 폴더의 파일을 wakeridge/wakeridge.github.io에 올린다."""
import html, os, re
os.chdir(os.path.dirname(os.path.abspath(__file__))); S='../shared/'
CSS='''*{box-sizing:border-box}:root{color-scheme:light dark;--bg:#f7f5fb;--ink:#211b3d;--sub:#625c7c;--card:#fff;--line:#d9d4e8;--btn:#6a4bc4;--bt:#fff}
@media(prefers-color-scheme:dark){:root{--bg:#18181b;--ink:#f2f2f4;--sub:#a3a3ab;--card:#232327;--line:#4a4a50;--btn:#ffb48a;--bt:#3a1f10}}
body{margin:0;background:var(--bg);color:var(--ink);font:17px/1.6 "Pretendard","Apple SD Gothic Neo","Malgun Gothic",system-ui,sans-serif;word-break:keep-all;overflow-wrap:break-word}
main{max-width:760px;margin:0 auto;padding:48px 20px 40px}.top{text-align:center}.top img.icon{width:80px;height:80px;border-radius:20px}h1{font-size:32px;line-height:1.3;margin:16px 0 8px}p{margin:0 0 12px}.sub{color:var(--sub)}
a{color:inherit}.b{display:block;max-width:420px;margin:12px auto;padding:14px 20px;border-radius:12px;border:1px solid var(--line);background:var(--card);text-decoration:none;font-weight:700;text-align:center}.b small{display:block;font-weight:400;color:var(--sub)}.b.main{background:var(--btn);border-color:var(--btn);color:var(--bt)}.b.main small{color:inherit}.b:focus-visible,footer a:focus-visible{outline:3px solid var(--ink);outline-offset:2px}
.shot{width:100%;height:auto;margin:32px 0 8px}ol{padding-left:24px}h2{font-size:21px;margin:32px 0 8px}li{margin:6px 0}footer{margin-top:40px;padding-top:20px;border-top:1px solid var(--line);font-size:15px;display:flex;flex-wrap:wrap;gap:8px 24px;justify-content:center}.small{font-size:14px;text-align:center;margin-top:20px}'''
R='https://github.com/Bongbono/wakeridge/releases/download/v1.0.2/'
T={'ko':dict(t='폰으로 PC를 켜고 끄세요',d='집에서도 밖에서도 돼요. 공유기 설정은 바꾸지 않아도 돼요.',w='윈도우 프로그램 받기',ws='PC에서 이 버튼을 누르세요',a='안드로이드 앱 받기',as_='안드로이드 10 이상',h='받은 다음에는',
 s=['PC에서 받은 파일을 열고 화면의 안내를 따라오세요.','폰으로 PC 화면의 QR 코드를 찍으세요. 앱을 먼저 설치했다면 앱이 PC를 찾아 줘요.'],n='아직 코드 서명이 없는 프로그램이라 윈도우가 "Windows의 PC 보호" 창을 띄울 수 있어요. 이 페이지에서 받은 파일이 맞다면 <b>추가 정보</b>를 누른 다음 <b>실행</b>을 누르세요.',alt='WakeRidge 윈도우 프로그램과 안드로이드 앱 화면',p='개인정보 처리방침',g='자세한 소개와 소스 코드',gl='https://github.com/Bongbono/wakeridge/blob/main/README.ko.md',o='English',ol='/en.html',pre='ko-',pl='/privacy.html',back='처음으로',x='문제가 있나요? <a href="https://github.com/Bongbono/wakeridge/issues">GitHub Issues</a>에 남기거나 <a href="mailto:bongbono.dev@gmail.com">bongbono.dev@gmail.com</a> 으로 알려 주세요. 보안 문제는 공개된 곳에 쓰지 말고 메일로 먼저 알려 주세요.</p>\n<p class="sub small">WakeRidge는 AI를 이용해 만들었어요. 무엇을 만들지 정하고 실제로 써 보며 다듬는 일은 사람이 했어요.<br>보안에 신경 써서 만들고 점검했지만, 완벽한 보안을 보장할 수는 없어요. WakeRidge는 무료로 있는 그대로 제공되고, 해킹, 고장, 자료 손실을 포함해 사용하다 생긴 어떤 손해도 법이 허용하는 범위에서 책임지지 않아요. PC를 끄기 전에는 작업을 저장해 주세요. 정확한 내용은 <a href="https://github.com/Bongbono/wakeridge/blob/main/LICENSE">라이선스</a>의 15조와 16조에 있어요.'),
'en':dict(t='Turn your PC on and off from your phone',d='At home or away. No router settings to change.',w='Download for Windows',ws='Press this button on your PC',a='Download the Android app',as_='Android 10 or later',h='After the download',
 s=['Open the file on your PC and follow the steps on the screen.','Scan the QR code on the PC with your phone. If you installed the app first, it looks for your PC.'],n='The program is not code-signed yet, so Windows may show "Windows protected your PC". If you downloaded the file from this page, press <b>More info</b>, then <b>Run anyway</b>.',alt='WakeRidge for Windows and the Android app',p='Privacy policy',g='More about WakeRidge and its source code',gl='https://github.com/Bongbono/wakeridge',o='한국어',ol='/',pre='',pl='/privacy-en.html',back='Home',x='Something not working? Leave a message in <a href="https://github.com/Bongbono/wakeridge/issues">GitHub Issues</a> or write to <a href="mailto:bongbono.dev@gmail.com">bongbono.dev@gmail.com</a>. If you find a security problem, please do not post it in public. Write to the email address first.</p>\n<p class="sub small">WakeRidge was made with the help of AI. A person decided what to build, and tried it out and refined it.<br>WakeRidge was built and reviewed with security in mind, but perfect security cannot be guaranteed. It is free and provided as is. To the extent permitted by law, the developer is not liable for any damage from using it, including hacking, malfunction or data loss. Save your work before you turn off a PC. For the exact terms, see sections 15 and 16 of the <a href="https://github.com/Bongbono/wakeridge/blob/main/LICENSE">license</a>.')}
def page(l,title,body): return f'<!DOCTYPE html>\n<html lang="{l}">\n<head>\n<meta charset="utf-8">\n<meta name="viewport" content="width=device-width,initial-scale=1">\n<title>{title}</title>\n<link rel="icon" href="/icon.svg">\n<meta name="description" content="{T[l]["d"]}">\n<style>{CSS}</style>\n</head>\n<body>\n<main>\n{body}\n</main>\n</body>\n</html>\n'
for l,t in T.items():
    first='''<script>if(!/^ko/i.test(navigator.language)&&!document.referrer.startsWith(location.origin))location.replace('/en.html')</script>\n''' if l=='ko' else ''
    open('index.html' if l=='ko' else 'en.html','w').write(page(l,'WakeRidge',first+f'''<div class="top"><img class="icon" src="/icon.svg" alt=""><h1>{t['t']}</h1><p class="sub">{t['d']}</p>
<a class="b main" href="{R}WakeRidge-Setup-v1.0.2.exe">{t['w']}<small>{t['ws']}</small></a>
<a class="b" href="{R}WakeRidge-v1.0.2.apk">{t['a']}<small>{t['as_']}</small></a></div>
<picture><source media="(prefers-color-scheme: dark)" srcset="/hero-{t['pre']}dark.webp"><img class="shot" src="/hero-{t['pre']}light.webp" width="1470" height="998" alt="{t['alt']}"></picture>
<h2>{t['h']}</h2><ol>{''.join('<li>'+s+'</li>' for s in t['s'])}</ol><p class="sub">{t['n']}</p>
<footer><a href="{t['gl']}">{t['g']}</a><a href="{t['pl']}">{t['p']}</a><a href="{t['ol']}">{t['o']}</a></footer>
<p class="sub small">{t['x']}</p>'''))
    out=[];inl=False
    for x in open(S+f'privacy.{l}.md').read().split('\n'):
        x=html.escape(x.strip()); li=x.startswith('- ')
        if li and not inl: out.append('<ul>')
        if inl and not li: out.append('</ul>')
        inl=li; x=re.sub(r'([\w.]+@[\w.]+\w)',r'<a href="mailto:\1">\1</a>',re.sub(r'(https://[^\s)]+[^\s).])',r'<a href="\1">\1</a>',x))
        if li: out.append('<li>'+x[2:]+'</li>')
        elif x.startswith('## '): out.append('<h2>'+x[3:]+'</h2>')
        elif x.startswith('# '): out.append('<h1>'+x[2:]+'</h1>')
        elif x: out.append('<p>'+x+'</p>')
    other='/privacy-en.html' if l=='ko' else '/privacy.html'
    open('privacy.html' if l=='ko' else 'privacy-en.html','w').write(page(l,'WakeRidge '+t['p'],'\n'.join(out)+f'\n<footer><a href="{"/" if l=="ko" else "/en.html"}">{t["back"]}</a><a href="{other}">{t["o"]}</a></footer>'))
