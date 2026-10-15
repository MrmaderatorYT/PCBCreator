#!/usr/bin/env python3
"""Official native KiCad DRC/Gerber proof with immutable source and output fingerprints."""
import argparse,datetime,hashlib,json,os,shutil,subprocess,sys,tempfile
from pathlib import Path
p=argparse.ArgumentParser();p.add_argument('--fixtures',type=Path,required=True);p.add_argument('--kicad-cli',type=Path,required=True);a=p.parse_args()
project=Path(__file__).resolve().parents[1];fixtures=a.fixtures.resolve();cli=a.kicad_cli.resolve();output=project/'build/differential-routing-native';output.mkdir(parents=True,exist_ok=True);run=Path(tempfile.mkdtemp(prefix='checked-',dir=output));config=run/'config';config.mkdir();env=os.environ.copy();env['KICAD_CONFIG_HOME']=str(config)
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
# Native negatives preserve the generated coupled membership while violating one authored bound.
negative_cases=[
 ('gap-moved-coupled','pair-straight-ninety','pcb','(start 5 15.3) (end 30 15.3)','(start 5 15.4) (end 30 15.4)','diff_pair_gap_out_of_range'),
 ('pair-skew','pair-corner-ninety','dru','(constraint skew (max 2mm)','(constraint skew (max 0.01mm)','skew_out_of_range'),
 ('pair-target-length','pair-tuned-ninety','dru','(min 28.99mm) (opt 29mm) (max 29.01mm)','(min 29.99mm) (opt 30mm) (max 30.01mm)','length_out_of_range'),
 ('pair-width','pair-straight-ninety','dru','(constraint track_width (min 0.3mm) (opt 0.3mm) (max 0.3mm))','(constraint track_width (min 0.4mm) (opt 0.4mm) (max 0.4mm))','track_width')]
for name,source_case,extension,old,new,expected in negative_cases:
 target=run/('negative-'+name);target.mkdir();inputs=target/'input';shutil.copytree(fixtures/source_case,inputs);file=inputs/('project.kicad_'+extension);text=file.read_text();assert text.count(old)==1,(name,old);file.write_text(text.replace(old,new));report=target/'drc.json';command([str(cli),'pcb','drc','--format','json','--output',str(report),str(inputs/'project.kicad_pcb')]);native=json.loads(report.read_text());errors={v['type'] for v in native['violations'] if v['severity']=='error'};assert expected in errors,(name,expected,errors);summary.append(f'PASS native negative {name}: {expected} detected with coupled membership retained')
# Record the explicit native-vs-copper-centre via convention boundary, rather than masking it.
via_source=fixtures/'through-via-height';target=run/'via-length-convention';target.mkdir();inputs=target/'input';shutil.copytree(via_source,inputs);via_proof=json.loads((via_source/'length-proof.json').read_text())['lengths'][0];centre=via_proof['length'];dru=inputs/'project.kicad_dru';dru.write_text(dru.read_text()+f"\n(rule \"Fixture copper-centre via boundary\" (condition \"A.NetName == 'USB_P'\") (constraint length (min {centre-.01}mm) (max {centre+.01}mm)))\n");report=target/'drc.json';command([str(cli),'pcb','drc','--format','json','--output',str(report),str(inputs/'project.kicad_pcb')]);native=json.loads(report.read_text());length_errors=[v for v in native['violations'] if v['severity']=='error' and v['type']=='length_out_of_range'];assert len(length_errors)==1 and '26.6000' in length_errors[0]['description'];assert not native['unconnected_items'];summary.append(f'PASS native via convention boundary: CAM copper-centre length {centre:.6f} mm; KiCad10 native DRC reports 26.6000 mm; incompatible authored pair export is explicitly rejected')
parsed=subprocess.run([sys.executable,str(project/'tools/validate-differential-routing.py'),str(fixtures),str(run)],capture_output=True,text=True);assert parsed.returncode==0,parsed.stdout+parsed.stderr
assert before=={str(p.relative_to(fixtures)):sha(p) for p in fixtures.rglob('*') if p.is_file()};assert source['sourceSha256']=={key:sha(project/key) for key in source['sourceSha256']}
manifest={'checkedUtc':datetime.datetime.now(datetime.timezone.utc).isoformat(),'kicadVersion':version,'kicadSha256':sha(cli),'fixtureSha256':before,'sourceManifest':str(fixtures.parent/'source-manifest.json'),'sourceManifestSha256':sha(fixtures.parent/'source-manifest.json'),'commands':commands,'outputSha256':{str(p.relative_to(run)):sha(p) for p in run.rglob('*') if p.is_file()}}
(run/'manifest.json').write_text(json.dumps(manifest,indent=2)+'\n');report='Checked UTC: '+manifest['checkedUtc']+'\n'+'\n'.join(summary)+'\n'+parsed.stdout+'\nNative manifest: '+str(run/'manifest.json')+'\n';(project/'docs/differential-routing-native-validation.txt').write_text(report);print(report)
