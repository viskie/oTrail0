#!/usr/bin/env python3
"""Compile a separate module and append its version to the signed catalog, preserving old artifacts."""
import argparse,base64,hashlib,json,os,pathlib,subprocess,tempfile,zipfile
root=pathlib.Path(__file__).resolve().parents[1];releases=root/'modules/releases'
p=argparse.ArgumentParser();p.add_argument('module',choices=['god','cam','bt','logger','reports','pop3','files','phone','sms','browser','opay','docs','kb','device','shell-manager']);p.add_argument('version');p.add_argument('--output-dir',type=pathlib.Path,help='Build into a private staging catalogue instead of releases');p.add_argument('--ref',default='main',help='Git ref for staged module download URLs');args=p.parse_args()
if args.output_dir:
 releases=args.output_dir.resolve()
 releases.mkdir(parents=True,exist_ok=True)
 if not (releases/'catalog.json').exists():(releases/'catalog.json').write_bytes((root/'modules/releases/catalog.json').read_bytes())
sdk=pathlib.Path(os.environ['ANDROID_HOME']);java=pathlib.Path(os.environ['JAVA_HOME']);classes=root/'app/build/intermediates/javac/debug/compileDebugJavaWithJavac/classes'
modules={'god':('GOD','mod1','in.otrail.extensions.mod1.SourceStudio',23,35),
         'cam':('CAM','mod2','in.otrail.extensions.cam.CameraModule',24,30),
         'bt':('BTKEYBOARD','mod4','in.otrail.extensions.btkeyboard.BtKeyboardModule',57,30),
         'logger':('LOGGER','mod6','in.otrail.extensions.logger.LoggerModule',58,30),
         'reports':('REPORTS','mod5','in.otrail.extensions.reports.ReportsModule',79,30),
         'pop3':('POP3','mod7','in.otrail.extensions.pop3.Pop3Module',53,30),
         'files':('FILES','mod8','in.otrail.extensions.files.FileManagerModule',53,30),
         'phone':('PHONE','mod9','in.otrail.extensions.phone.PhoneModule',82,30),
         'sms':('SMS','mod10','in.otrail.extensions.sms.SmsModule',67,30),
         'browser':('BROWSER','mod11','in.otrail.extensions.browser.BrowserModule',53,30),
         'opay':('UPI-Pe','mod12','in.otrail.extensions.opay.OpayModule',64,30),
         'docs':('TP','mod13','in.otrail.extensions.docs.DocsModule',90,30),
         'device':('Device Shell','mod15','in.otrail.extensions.device.DeviceShell',85,30),
         'shell-manager':('DEBIAN','mod3','in.otrail.extensions.mod1.DebianShell',85,35),
         'kb':('KB','mod14','in.otrail.extensions.kb.KeyboardModule',91,30)}
name,mid,entry,min_app,min_sdk=modules[args.module]
# Vendored pure-Java libraries (for example the ZXing QR codec) are linked into the
# module DEX because a downloaded module cannot rely on host-only classes.
libs=sorted((root/f'modules/{mid}/libs').glob('*.jar'))
sources=list((root/f'modules/{mid}/src').rglob('*.java'))
shared=list((root/'modules/cls/src').rglob('*.java'))
sources.extend(shared)
if args.module=='shell-manager':
 sources.extend(next((root/'modules/mod1/src').rglob(n)) for n in ['WordPredictor.java','ColorPickerView.java'])
if args.module=='docs':
 libs+=sorted((root/'modules/mod8/libs').glob('*.jar'))
 sources.extend(next((root/'modules/mod8/src').rglob(n)) for n in ['EditorStorage.java','RemoteFolders.java','GoogleDrive.java','ProjectStorage.java'])
build=root/f'modules/{mid}/build/package-{args.version}';build.mkdir(parents=True,exist_ok=True);compiled=build/'classes';compiled.mkdir(exist_ok=True)
subprocess.run([str(java/'bin/javac'),'-source','8','-target','8','-Xlint:-options','-classpath',os.pathsep.join([str(sdk/'platforms/android-37.0/android.jar'),str(classes),*map(str,libs)]),'-d',str(compiled),*map(str,sources)],check=True)
jar=build/'module.jar'
with zipfile.ZipFile(jar,'w',zipfile.ZIP_DEFLATED) as z:
 for file in compiled.rglob('*.class'):z.write(file,file.relative_to(compiled).as_posix())
 for lib in libs:
  with zipfile.ZipFile(lib) as source:
   for member in source.namelist():
    if member.endswith('.class') and not member.startswith('META-INF/'):z.writestr(member,source.read(member))
subprocess.run([str(java/'bin/java'),'-Xmx512m','-cp',str(sdk/'build-tools/36.0.0/lib/d8.jar'),'com.android.tools.r8.D8','--min-api','30','--lib',str(sdk/'platforms/android-37.0/android.jar'),'--classpath',str(classes),'--output',str(build),str(jar)],check=True)
manifest=dict(id=mid,name=name,version=args.version,api=1,minApp=min_app,minSdk=min_sdk,entry=entry)
output=releases/(name.replace(' ','-')+'-'+args.version+'.oTrail0')
if output.exists():raise SystemExit('Published module versions are immutable; use a new version')
with zipfile.ZipFile(output,'w',zipfile.ZIP_DEFLATED) as z:
 z.write(build/'classes.dex','classes.dex');z.writestr('module.json',json.dumps(manifest));z.write(root/f'modules/{mid}/README.md','README.md')
 if args.module=='shell-manager':z.write(root/'modules/mod3/assets/capsule.rc','capsule.rc')
 if args.module=='device':
  for name in ['rc','help.sh']:z.write(root/'modules/mod15/assets'/name,name)
  z.write(root/'modules/mod15/build/vector-add.spv','vector-add.spv')
 if args.module in ('docs','shell-manager'):
  assets=root/'modules/mod3/terminal'
  page=(assets/'terminal.html').read_text()
  for marker,name in [('__CSS__','xterm.css'),('__XTERM__','xterm.js'),('__FIT__','addon-fit.js')]:
   page=page.replace(marker,(assets/name).read_text())
  z.writestr('terminal.html',page.replace('__FONT__',base64.b64encode((assets/'mono.woff2').read_bytes()).decode()))
  for licence in assets.glob('LICENSE-*'):z.write(licence,'LICENSES/'+licence.name)
 if args.module in ('files','docs'):
  for license_file in (root/'modules/mod8/libs').glob('LICENSE*.txt'):z.write(license_file,'LICENSES/'+license_file.name)
 if args.module=='god':
  with zipfile.ZipFile(releases/'GOD-1.0.0.oTrail0') as old:z.writestr('studio.json',old.read('studio.json'))
envelope=json.loads((releases/'catalog.json').read_text());payload=base64.b64decode(envelope['payload']);key=pathlib.Path.home()/'.local/share/otrail/module-signing.pem'
public=subprocess.check_output(['openssl','pkey','-in',str(key),'-pubout']);pub=build/'public.pem';pub.write_bytes(public);sig=build/'signature';sig.write_bytes(base64.b64decode(envelope['signature']))
subprocess.run(['openssl','dgst','-sha256','-verify',str(pub),'-signature',str(sig)],input=payload,check=True)
catalog=json.loads(payload)
notes={'god':'Three-column landscape controls; existing GOD settings, drafts, sources and toolchains retained. Debian shell keyboard cursor and input serialization fixed.',
       'cam':'Camera2 photo capture, geotags/time/stop metadata, photo index, stop albums, configurable public photo folder, and media sync by capture time with stop association. Controls follow camera capabilities.',
       'bt':'Split keyboard with draggable halves, haptic key feedback, bulk text through the existing HID queue, and single or multiple file sharing.',
       'logger':'Host-observed module lifecycle, task and crash log with searchable UI, error filter and text export.',
       'reports':'Custom date range pickers use the navigation search popup background.',
       'pop3':'Multi-mailbox POP3 client with an offline inbox per account, encrypted transport and automatic sync whenever the module opens.',
       'files':'Project-folder picker for TP tree with local, Debian, SFTP and Google Drive tabs. Keeps Open, Save As and terminal-import modes.',
       'phone':'Live status, duration and call controls below one aligned dial pad, with in-call DTMF.',
       'sms':'Activation requests the default SMS role, followed by outstanding messaging and notification permissions.',
       'browser':'Independent tabs, desktop Firefox user agent for all requests, compact toolbar/dev tools, and persistent cookies.',
       'opay':'Screenshots enabled in UPI-Pe. The payment form identifies names supplied by scanned QRs.',
       'docs':'TP project tree with SHELL | TREE left pane, local/SFTP/Google Drive folders and broker-restart Reset Shell. Keeps the editor buffer while the shell resets.',
       'device':'Android device shell, per-backend command discovery and Vulkan compute.',
       'shell-manager':'Debian and Android PTY tabs, explicit capsules, FILES integration, and a collapsible action menu.',
       'kb':'The keyboard preview follows USB and Bluetooth hardware keyboard availability.'}[args.module]
release=dict(manifest,url='https://raw.githubusercontent.com/viskie/oTrail0/'+args.ref+'/modules/releases/'+output.name,sha256=hashlib.sha256(output.read_bytes()).hexdigest(),sizeBytes=output.stat().st_size,notes=notes)
if args.module=='god':
 previous=next(item for item in catalog['versions'] if item['id']=='mod1');release.update(installSalt=previous['installSalt'],installHash=previous['installHash'])
assert not any((r['id'],r['version'])==(mid,args.version) for r in catalog['versions'])
catalog['versions'].insert(0,release);data=json.dumps(catalog,sort_keys=True,separators=(',',':')).encode();signature=subprocess.check_output(['openssl','dgst','-sha256','-sign',str(key)],input=data)
(releases/'catalog.json').write_text(json.dumps(dict(payload=base64.b64encode(data).decode(),signature=base64.b64encode(signature).decode()),indent=2)+'\n')
(releases/'SHA256SUMS').write_text(''.join(hashlib.sha256(f.read_bytes()).hexdigest()+'  '+f.name+'\n' for f in sorted(releases.iterdir()) if f.is_file() and f.name not in {'SHA256SUMS','catalog.json'}))
print('Packaged',output.name)
