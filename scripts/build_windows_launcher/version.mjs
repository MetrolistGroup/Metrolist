import { readFileSync, writeFileSync } from 'node:fs';
import { NtExecutable, NtExecutableResource } from 'pe-library';

const path = process.argv[2];
const exe = NtExecutable.from(readFileSync(path));
const resources = NtExecutableResource.from(exe);
const isVersion = entry => entry.type === 16; // RT_VERSION
const versions = resources.entries.filter(isVersion);
console.log('ARM64 launcher version resource languages:', versions.map(entry => entry.lang));

// jpackage can leave the localized OpenJDK template alongside the neutral app
// resource. Keep the app bytes intact, including jpackage's padded string values.
if (versions.length !== 1) {
    const app = versions.find(entry => entry.lang === 0);
    const template = versions.find(entry => entry.lang !== 0);
    if (versions.length !== 2 || !app || !template || app.id !== template.id ||
        !Buffer.from(template.bin).includes('jpackageapplauncherw.exe\0', 0, 'utf16le')) {
        throw new Error('Unexpected ARM64 launcher version resources');
    }

    resources.removeResourceEntry(template.type, template.id, template.lang);
    resources.outputResource(exe);
    const output = exe.generate();
    const remaining = NtExecutableResource.from(NtExecutable.from(output)).entries.filter(isVersion);
    if (remaining.length !== 1 || remaining[0].lang !== app.lang || remaining[0].id !== app.id ||
        !Buffer.from(remaining[0].bin).equals(Buffer.from(app.bin))) {
        throw new Error('Failed to preserve the ARM64 launcher version');
    }
    writeFileSync(path, Buffer.from(output));
    console.log('Removed the duplicate jpackage template version');
}
