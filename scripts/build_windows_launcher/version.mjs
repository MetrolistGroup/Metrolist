import { readFileSync, writeFileSync } from 'node:fs';
import { NtExecutable, NtExecutableResource } from 'pe-library';
import { Resource } from 'resedit';

// jpackage adds a neutral Metrolist version resource but can leave a localized
// version from its launcher template. Windows and SignPath read different ones.
const path = 'unsigned/arm64/Metrolist.exe';
const exe = NtExecutable.from(readFileSync(path));
const resources = NtExecutableResource.from(exe);
const versions = Resource.VersionInfo.fromEntries(resources.entries);
const app = versions.find(entry => entry.lang === 0);
if (!app) throw new Error('Missing jpackage application version');
const [language] = app.getAllLanguagesForStringValues();
const { ProductName, ProductVersion, FileVersion } = app.getStringValues(language);
if (ProductName !== 'Metrolist' || ProductVersion !== process.env.APP_VERSION) {
    throw new Error('Unexpected ARM64 application version');
}

let changed = false;
for (const entry of versions) {
    if (entry === app) continue;
    for (const locale of entry.getAllLanguagesForStringValues()) {
        const original = entry.getStringValues(locale);
        if (original.ProductName === ProductName && original.ProductVersion === ProductVersion) continue;
        if (original.OriginalFilename !== 'jpackageapplauncherw.exe') {
            throw new Error('Unexpected localized version in the ARM64 launcher');
        }
        entry.setStringValues(locale, { ProductName, ProductVersion, FileVersion });
        for (const field of ['fileVersionMS', 'fileVersionLS', 'productVersionMS', 'productVersionLS']) {
            entry.fixedInfo[field] = app.fixedInfo[field];
        }
        entry.outputToResourceEntries(resources.entries);
        changed = true;
    }
}
if (changed) {
    resources.outputResource(exe);
    writeFileSync(path, Buffer.from(exe.generate()));
}
