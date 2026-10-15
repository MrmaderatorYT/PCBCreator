#!/usr/bin/env python3
"""Independently interpret exact BOM reference identities from standalone fixtures.

No application parser or geometry module is imported. Run after compiling
AssemblyReferenceFixtures.java and passing its output directory as the sole argument.
"""
import csv
import hashlib
import json
from pathlib import Path
import sys

folder = Path(sys.argv[1])
source = json.loads((folder / 'source.pcbcreator').read_text(encoding='utf-8'))
expected = {component['reference']: component for component in source['components']}
assert len(expected) == len(source['components'])
with (folder / 'BOM.csv').open(encoding='utf-8', newline='') as stream:
    rows = list(csv.DictReader(stream))
seen = set()
ambiguous_display_found = False
for row in rows:
    references = json.loads(row['ReferenceListJSON'])
    assert isinstance(references, list) and references
    assert all(isinstance(reference, str) for reference in references)
    assert int(row['Quantity']) == len(references)
    ambiguous_display_found |= len(row['References'].split(' ')) != len(references)
    for reference in references:
        assert reference in expected and reference not in seen
        seen.add(reference)
        component = expected[reference]
        assert row['Fit'] == ('FITTED' if component.get('fitted', True) else 'DNP')
        assert row['Footprint'] == component['libraryId']
        assert row['Value'] == component['value']
assert seen == set(expected)
assert ambiguous_display_found, 'Fixture must demonstrate why the readable display is ambiguous'
sha = lambda path: hashlib.sha256(path.read_bytes()).hexdigest()
proof = {'status': 'PASS', 'independentParser': 'Python stdlib csv/json; no application parser',
         'references': len(seen), 'groups': len(rows), 'readableDisplayAmbiguityDemonstrated': True,
         'sha256': {name: sha(folder / name) for name in ['source.pcbcreator', 'BOM.csv']},
         'validatorSha256': sha(Path(__file__))}
(folder / 'independent-csv-proof.json').write_text(json.dumps(proof, indent=2) + '\n', encoding='utf-8')
print(json.dumps(proof, indent=2))
