#!/usr/bin/env python3
"""Use official KiCad CLI with isolated config/output, then independent CAM and DRC assertions."""
import argparse,datetime,hashlib,json,os,subprocess,sys,tempfile
from pathlib import Path
p=argparse.ArgumentParser();p.add_argument('--fixtures',type=Path,required=True);p.add_argument('--kicad-cli',type=Path,required=True);a=p.parse_args()
project=Path(__file__).resolve().parents[1];fixtures=a.fixtures.resolve();cli=a.kicad_cli.resolve()
output=project/'build/layer-stack-native';output.mkdir(parents=True,exist_ok=True);run=Path(tempfile.mkdtemp(prefix='checked-',dir=output));config=run/'config';config.mkdir();env=os.environ.copy();env['KICAD_CONFIG_HOME']=str(config)
sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest()
before={str(p.relative_to(fixtures)):sha(p) for p in fixtures.rglob('*') if p.is_file() and p.suffix in ['.kicad_pcb','.kicad_pro','.kicad_dru','.pcbcreator']}
source_manifest=json.loads((fixtures.parent/'source-manifest.json').read_text());source_before={key:sha(project/key) for key in source_manifest['sourceSha256']};assert source_before==source_manifest['sourceSha256'],'Fixture source is stale; rebuild before native validation'
commands=[]
def command(args):
    commands.append(args);r=subprocess.run(args,env=env,capture_output=True,text=True);(run/f'command-{len(commands)}.txt').write_text(r.stdout+r.stderr)
    if r.returncode:raise RuntimeError(r.stdout+r.stderr)
    return r.stdout+r.stderr
version=command([str(cli),'--version']).strip();assert version=='10.0.6',version
for count in [4,6,8,32]:
    target=run/f'layers-{count}';target.mkdir();layers=['F.Cu']+[f'In{i}.Cu' for i in range(1,count-1)]+['B.Cu','F.Mask','B.Mask','Edge.Cuts']
    command([str(cli),'pcb','export','gerbers','--check-zones','--layers',','.join(layers),'--output',str(target/'gerbers')+os.sep,str(fixtures/f'layers-{count}'/'project.kicad_pcb')])
checks={'low-class-pass':set(),'class-width-fail':{'track_width'},'class-drill-fail':{'drill_out_of_range'},'class-edge-fail':{'copper_edge_clearance'},'pair-clearance-fail':{'clearance'},'pair-clearance-pass':set()}
physical={'track_width','drill_out_of_range','copper_edge_clearance','clearance','hole_clearance','hole_to_hole'}
summary=[]
for name,expected in checks.items():
    report=run/(name+'.json');command([str(cli),'pcb','drc','--format','json','--output',str(report),str(fixtures/name/'project.kicad_pcb')]);data=json.loads(report.read_text());assert data['kicad_version']==version
    found={i['type'] for i in data['violations'] if i['severity']=='error'};targeted=found&physical
    assert targeted==expected,(name,expected,targeted,found)
    core=(fixtures/name/'core-drc.txt').read_text();code={'track_width':'TRACK_WIDTH','drill_out_of_range':'DRILL_SIZE','copper_edge_clearance':'BOARD_EDGE','clearance':'COPPER_CLEARANCE'}
    for issue in expected:assert code[issue] in core,(name,core)
    summary.append(f'PASS native DRC {name}: {sorted(targeted)}')
parsed=subprocess.run([sys.executable,str(project/'tools/validate-layer-stack.py'),str(fixtures),str(run)],capture_output=True,text=True);assert parsed.returncode==0,parsed.stdout+parsed.stderr
assert before=={str(p.relative_to(fixtures)):sha(p) for p in fixtures.rglob('*') if p.is_file() and p.suffix in ['.kicad_pcb','.kicad_pro','.kicad_dru','.pcbcreator']},'Source fixture changed'
assert source_before=={key:sha(project/key) for key in source_before},'Source changed during native validation'
manifest={'checkedUtc':datetime.datetime.now(datetime.timezone.utc).isoformat(),'kicadVersion':version,'kicadSha256':sha(cli),'fixtures':str(fixtures),'fixtureSha256':before,'verifierSha256':sha(project/'tools/validate-layer-stack.py'),'runnerSha256':sha(Path(__file__)),'commands':commands,'outputSha256':{str(p.relative_to(run)):sha(p) for p in run.rglob('*') if p.is_file()},'sourceManifest':str(fixtures.parent/'source-manifest.json'),'sourceManifestSha256':sha(fixtures.parent/'source-manifest.json')}
(run/'manifest.json').write_text(json.dumps(manifest,indent=2)+'\n');report='Checked UTC: '+manifest['checkedUtc']+'\n'+'\n'.join(summary)+'\n'+parsed.stdout+'\nNative manifest: '+str(run/'manifest.json')+'\n';(project/'docs/layer-stack-native-validation.txt').write_text(report);print(report)
