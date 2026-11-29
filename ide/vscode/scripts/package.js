// Packages the extension with the one version of GlassBox from the root gradle.properties.
'use strict';

const fs = require('fs');
const path = require('path');
const { execFileSync } = require('child_process');

const properties = fs.readFileSync(path.join(__dirname, '..', '..', '..', 'gradle.properties'), 'utf8');
const match = properties.match(/^version\s*=\s*(\S+)\s*$/m);
if (!match) {
  throw new Error('No version in gradle.properties');
}
const version = match[1];
execFileSync(
  'npx',
  ['--yes', '@vscode/vsce@4.1.1', 'package', version,
    '--no-git-tag-version', '--no-update-package-json', '--no-dependencies',
    '--out', `glassbox-${version}.vsix`],
  { cwd: path.join(__dirname, '..'), stdio: 'inherit' });
