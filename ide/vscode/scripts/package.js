// Packages the extension with the one version of GlassBox from the root gradle.properties.
'use strict';

const fs = require('fs');
const path = require('path');
const { execFileSync } = require('child_process');

const repoRoot = path.join(__dirname, '..', '..', '..');
const extension = path.join(__dirname, '..');
const properties = fs.readFileSync(path.join(repoRoot, 'gradle.properties'), 'utf8');
const match = properties.match(/^version\s*=\s*(\S+)\s*$/m);
if (!match) {
  throw new Error('No version in gradle.properties');
}
const version = match[1];

// The extension bundles agent/glassbox-jdt.jar (ASM, relocated, BSD-3-Clause): NOTICE and
// THIRD-PARTY-NOTICES travel with the vsix too (RELEASE.md). LICENSE is already a tracked copy here.
for (const name of ['NOTICE', 'THIRD-PARTY-NOTICES']) {
  fs.copyFileSync(path.join(repoRoot, name), path.join(extension, name));
}

execFileSync(
  'npx',
  ['--yes', '@vscode/vsce@4.1.1', 'package', version,
    '--no-git-tag-version', '--no-update-package-json', '--no-dependencies',
    '--out', `glassbox-${version}.vsix`,
    // A local build (runVsCode) keeps the README's images relative, so they come from the installed
    // extension; a release lets vsce point them at GitHub, where the Marketplace loads them.
    ...(process.env.GLASSBOX_LOCAL === '1'
      ? ['--no-rewrite-relative-links']
      : ['--baseImagesUrl', 'https://github.com/macstab/glassbox/raw/HEAD/ide/vscode',
         '--baseContentUrl', 'https://github.com/macstab/glassbox/blob/HEAD/ide/vscode'])],
  { cwd: path.join(__dirname, '..'), stdio: 'inherit' });
