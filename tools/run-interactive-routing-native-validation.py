#!/usr/bin/env python3
"""Official native KiCad DRC/Gerber proof with immutable source and output fingerprints."""
import argparse,datetime,hashlib,json,os,shutil,subprocess,sys,tempfile
from pathlib import Path
p=argparse.ArgumentParser();p.add_argument('--fixtures',type=Path,required=True);p.add_argument('--kicad-cli',type=Path,required=True);a=p.parse_args()
project=Path(__file__).resolve().parents[1];fixtures=a.fixtures.resolve();cli=a.kicad_cli.resolve();output=project/'build/interactive-routing-native';output.mkdir(parents=True,exist_ok=True);run=Path(tempfile.mkdtemp(prefix='checked-',dir=output));config=run/'config';config.mkdir();env=os.environ.copy();env['KICAD_CONFIG_HOME']=str(config)
sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest();before={str(p.relative_to(fixtures)):sha(p) for p in fixtures.rglob('*') if p.is_file()};source=json.loads((fixtures.parent/'source-manifest.json').read_text());assert source['sourceSha256']=={key:sha(project/key) for key in source['sourceSha256']}
commands=[]
def command(args):
 commands.append(args);r=subprocess.run(args,env=env,capture_output=True,text=True);(run/f'command-{len(commands)}.txt').write_text(r.stdout+r.stderr)
 if r.returncode:raise RuntimeError(r.stdout+r.stderr)
 return r.stdout+r.stderr
version=command([str(cli),'--version']).strip();assert version=='10.0.6';summary=[]
physical={'track_width','drill_out_of_range','copper_edge_clearance','clearance','hole_clearance','hole_to_hole','shorting_items'}
for fixture in sorted(fixtures.iterdir()):
 data=json.loads((fixture/'source.pcbcreator').read_text());count=data['copperLayers'];target=run/fixture.name;target.mkdir();inputs=target/'input';shutil.copytree(fixture,inputs);layers=['F.Cu']+[f'In{i}.Cu' for i in range(1,count-1)]+['B.Cu','F.Mask','B.Mask','Edge.Cuts']
 command([str(cli),'pcb','export','gerbers','--check-zones','--layers',','.join(layers),'--output',str(target/'gerbers')+os.sep,str(inputs/'project.kicad_pcb')]);report=target/'drc.json';command([str(cli),'pcb','drc','--format','json','--output',str(report),str(inputs/'project.kicad_pcb')]);native=json.loads(report.read_text());assert native['kicad_version']==version;errors={v['type'] for v in native['violations'] if v['severity']=='error'};assert not errors,(fixture.name,errors)
 assert not native['unconnected_items'],(fixture.name,native['unconnected_items'])
 summary.append(f'PASS native DRC {fixture.name}: no physical violations; '+'all terminals connected')
parsed=subprocess.run([sys.executable,str(project/'tools/validate-interactive-routing.py'),str(fixtures),str(run)],capture_output=True,text=True);assert parsed.returncode==0,parsed.stdout+parsed.stderr
assert before=={str(p.relative_to(fixtures)):sha(p) for p in fixtures.rglob('*') if p.is_file()};assert source['sourceSha256']=={key:sha(project/key) for key in source['sourceSha256']}
manifest={'checkedUtc':datetime.datetime.now(datetime.timezone.utc).isoformat(),'kicadVersion':version,'kicadSha256':sha(cli),'fixtureSha256':before,'sourceManifest':str(fixtures.parent/'source-manifest.json'),'sourceManifestSha256':sha(fixtures.parent/'source-manifest.json'),'commands':commands,'outputSha256':{str(p.relative_to(run)):sha(p) for p in run.rglob('*') if p.is_file()}}
(run/'manifest.json').write_text(json.dumps(manifest,indent=2)+'\n');report='Checked UTC: '+manifest['checkedUtc']+'\n'+'\n'.join(summary)+'\n'+parsed.stdout+'\nNative manifest: '+str(run/'manifest.json')+'\n';(project/'docs/interactive-routing-native-validation.txt').write_text(report);print(report)
