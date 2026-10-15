#!/usr/bin/env python3
"""Qualify exact generated assembly data against the official KiCad CLI.

No application implementation is imported by this comparison. It compiles the Java
fixture author separately, then compares KiCad's effective BOM, fit-filtered native
placement and electrical XML partitions against persisted expectations. Every source,
command and output is recorded; native inputs are never normalized or rewritten.
"""
import argparse, csv, datetime, hashlib, json, math, os, shutil, subprocess, tempfile
import xml.etree.ElementTree as ET
from collections import defaultdict
from pathlib import Path

project=Path(__file__).resolve().parents[1]
parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('--kicad-cli',type=Path,required=True)
parser.add_argument('--java-home',type=Path)
args=parser.parse_args()

def cached(group,module,version):
    jars=list((Path.home()/'.gradle/caches/modules-2/files-2.1'/group/module/version).glob('*/'+module+'-'+version+'.jar'))
    assert len(jars)==1, f'Expected one cached {module} jar'
    return jars[0]
def sha(path):return hashlib.sha256(path.read_bytes()).hexdigest()
def partitions(mapping):
    groups=defaultdict(set)
    for key,value in mapping.items():groups[value].add(key)
    return {frozenset(g) for g in groups.values()}
def close(actual,wanted):assert math.isclose(float(actual),wanted,abs_tol=.00006),(actual,wanted)

def main():
    parent=project/'build/kicad-assembly-validation';parent.mkdir(parents=True,exist_ok=True)
    run=Path(tempfile.mkdtemp(prefix='checked-',dir=parent));classes=run/'classes';classes.mkdir()
    env=os.environ.copy();env['KICAD_CONFIG_HOME']=str(run/'kicad-config')
    cli=args.kicad_cli.resolve();assert cli.is_file()
    java_home=args.java_home or (Path(env['JAVA_HOME']) if env.get('JAVA_HOME') else None)
    java=str(java_home/'bin/java') if java_home else shutil.which('java');javac=str(java_home/'bin/javac') if java_home else shutil.which('javac')
    jts=cached('org.locationtech.jts','jts-core','1.20.0');junit=cached('junit','junit','4.13.2')
    sources=sorted((project/'core/src/main/java').rglob('*.java'))+[project/'core/src/test/java/com/ccs/pcbcreator/core/KiCadAssemblyTest.java',Path(__file__).resolve()]
    fingerprint=lambda:{str(p.relative_to(project)):sha(p) for p in sources}
    before=fingerprint();commands=[]
    def command(argv,log):
        result=subprocess.run([str(v) for v in argv],cwd=project,env=env,text=True,stdout=subprocess.PIPE,stderr=subprocess.STDOUT)
        log.write_text(result.stdout,encoding='utf-8');commands.append({'argv':[str(v) for v in argv],'exit':result.returncode,'log':str(log.relative_to(run))})
        assert result.returncode==0,result.stdout
        return result.stdout
    cp=os.pathsep.join([str(jts),str(junit)])
    command([javac,'--release','11','-cp',cp,'-d',classes,*sources[:-1]],run/'javac.log')
    command([java,'-cp',str(classes)+os.pathsep+cp,'com.ccs.pcbcreator.core.KiCadAssemblyTest',run/'fixtures'],run/'fixtures.log')
    version=command([cli,'version'],run/'version.log').strip();assert version.startswith('10.'),version
    reports=[]
    for directory in sorted((run/'fixtures').iterdir()):
        expected=json.loads((directory/'expected.json').read_text());pinmap={(p['ref'],p['pin']):p['net'] or ('unconnected',p['ref'],p['pin']) for p in expected['pins']}
        input_hash={p.name:sha(p) for p in directory.iterdir() if p.is_file()};native=directory/'native';native.mkdir()
        for index,selection in enumerate(expected['selections']):
            option=['--variant',selection['name']] if selection['name'] else []
            bom=native/f'{index}-bom.csv';log=native/f'{index}-bom.log'
            fields='Reference,Value,Manufacturer,MPN,Supplier,Supplier Part Number,Assembly Notes,DNP'
            command([cli,'sch','export','bom','--output',bom,'--fields',fields,'--labels',fields,'--sort-field','Reference','--keep-tabs','--keep-line-breaks',*option,directory/'project.kicad_sch'],log)
            with bom.open(newline='',encoding='utf-8-sig') as f:rows={r['Reference']:r for r in csv.DictReader(f)}
            assert set(rows)=={a['ref'] for a in selection['items']},(rows,selection)
            for item in selection['items']:
                row=rows[item['ref']]
                for native_field,key in [('Value','value'),('Manufacturer','manufacturer'),('MPN','mpn'),('Supplier','supplier'),('Supplier Part Number','supplierPart'),('Assembly Notes','notes')]:assert row[native_field]==item[key],(directory.name,selection['name'],item['ref'],native_field,row[native_field],item[key])
                assert row['DNP']==('' if item['fitted'] else 'DNP'),(row,item)
            pos=native/f'{index}-pos.csv'
            command([cli,'pcb','export','pos','--output',pos,'--side','both','--format','csv','--units','mm','--exclude-dnp',*option,directory/'project.kicad_pcb'],native/f'{index}-pos.log')
            with pos.open(newline='',encoding='utf-8-sig') as f:positions={r['Ref']:r for r in csv.DictReader(f)}
            fitted={a['ref']:a for a in selection['items'] if a['fitted']};assert set(positions)==set(fitted),(positions,fitted)
            for ref,item in fitted.items():
                row=positions[ref];assert row['Val']==item['value'];close(row['PosX'],item['x']);close(row['PosY'],-item['y']);assert row['Side']==('bottom' if item['bottom'] else 'top');close(float(row['Rot'])%360,(-item['rotation'])%360)
            netlist=native/f'{index}-netlist.xml'
            command([cli,'sch','export','netlist','--format','kicadxml','--output',netlist,*option,directory/'project.kicad_sch'],native/f'{index}-netlist.log')
            xml=ET.parse(netlist).getroot();actual={key:('unconnected',*key) for key in pinmap}
            components=xml.findall('./components/comp');assert {c.attrib['ref'] for c in components}=={a['ref'] for a in selection['items']}
            for net in xml.findall('./nets/net'):
                for node in net.findall('node'):
                    key=(node.attrib['ref'],node.attrib['pin']);assert key in actual,key;actual[key]=net.attrib['code']
            assert partitions(actual)==partitions(pinmap),(directory.name,selection['name'],partitions(actual),partitions(pinmap))
            reports.append(f"PASS {directory.name}/{selection['name'] or 'Base'}: exact {len(rows)} BOM rows, {len(positions)} fitted placements, {len(actual)} pins / {len(partitions(actual))} unchanged electrical partitions")
        assert input_hash=={name:sha(directory/name) for name in input_hash},'Original native inputs changed' # KiCad may create a separate project.kicad_prl workspace file.
    assert before==fingerprint(),'Source changed during native qualification'
    manifest={'checkedUtc':datetime.datetime.now(datetime.timezone.utc).isoformat(),'kicadVersion':version,'kicadCliSha256':sha(cli),'sourceSha256':before,'jtsSha256':sha(jts),'junitSha256':sha(junit),'commands':commands,'outputsSha256':{str(p.relative_to(run)):sha(p) for p in sorted(run.rglob('*')) if p.is_file()}}
    (run/'source-manifest.json').write_text(json.dumps(manifest,indent=2)+'\n')
    report='KiCad '+version+'\nManifest: '+str(run/'source-manifest.json')+'\n'+'\n'.join(reports)+'\n'
    (run/'validation.txt').write_text(report);(project/'docs/kicad-assembly-native-validation.txt').write_text(report);print(report,end='')
if __name__=='__main__':main()
