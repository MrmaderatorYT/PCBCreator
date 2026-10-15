// Reproducible rendering QA; Sharp is an external validation tool, absent from the Android runtime.
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const sharp = require(process.argv[3] || 'sharp');
const root = path.resolve(process.argv[2]);
(async () => {
  const outputs = {};
  for (const [folder, file] of [
    ['demo-base', 'assembly-top.svg'], ['demo-economy', 'assembly-top.svg'],
    ['bottom-cutout', 'assembly-bottom.svg'], ['outside-draft', 'assembly-bottom.svg']
  ]) {
    const input = path.join(root, folder, file);
    const output = input.replace('.svg', '.png');
    await sharp(input, {density: 144}).resize(1200, 850, {
      fit: 'contain', background: '#ffffff'
    }).flatten({background: '#ffffff'}).png().toFile(output);
    for (const filePath of [input, output]) {
      outputs[path.relative(root, filePath)] = crypto.createHash('sha256')
        .update(fs.readFileSync(filePath)).digest('hex');
    }
  }
  fs.writeFileSync(path.join(root, 'render-manifest.json'), JSON.stringify({
    checkedUtc: new Date().toISOString(), node: process.version, renderer: sharp.versions, sha256: outputs
  }, null, 2) + '\n');
  console.log('Rendered four SVG fixtures; exact source/output hashes saved.');
})().catch(error => { console.error(error); process.exit(1); });
