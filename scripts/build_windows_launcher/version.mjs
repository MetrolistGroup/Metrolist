import { readFileSync, writeFileSync } from 'node:fs';
import { NtExecutable, NtExecutableResource } from 'pe-library';
import { Resource } from 'resedit';

// jpackage can leave a localized launcher template alongside the application's
// version record. Windows and SignPath may pick different records.
const path = process.argv[2];
const exe = NtExecutable.from(readFileSync(path));
const resources = NtExecutableResource.from(exe);

function records(resources) {
    return Resource.VersionInfo.fromEntries(resources.entries).flatMap(entry => {
        const locales = entry.getAllLanguagesForStringValues();
        if (!locales.length) throw new Error('Empty ARM64 launcher version resource');
        return locales.map(locale => ({ entry, locale, fields: entry.getStringValues(locale) }));
    });
}

function isApp({ fields }) {
    return fields.ProductName === 'Metrolist' && fields.ProductVersion === process.env.SIGNING_VERSION;
}

const versions = records(resources);
const app = versions.find(isApp);
if (!app) throw new Error('Missing Metrolist product version in the ARM64 launcher');

const templates = versions.filter(record => !isApp(record));
for (const { entry, locale, fields } of templates) {
    if (fields.OriginalFilename !== 'jpackageapplauncherw.exe') {
        throw new Error('Unexpected localized version in the ARM64 launcher');
    }
    // Keep the template copyright alongside the app's own notice.
    const notices = [...new Set([app.fields.LegalCopyright, fields.LegalCopyright].filter(Boolean))];
    entry.setStringValues(locale, { ...app.fields, LegalCopyright: notices.join(' / ') });
    for (const field of ['fileVersionMS', 'fileVersionLS', 'productVersionMS', 'productVersionLS']) {
        entry.fixedInfo[field] = app.entry.fixedInfo[field];
    }
    entry.outputToResourceEntries(resources.entries);
}
if (templates.length) {
    resources.outputResource(exe);
    const output = exe.generate();
    const updated = records(NtExecutableResource.from(NtExecutable.from(output)));
    if (updated.length !== versions.length || !updated.every(isApp)) {
        throw new Error('Inconsistent ARM64 launcher version after packaging');
    }
    writeFileSync(path, Buffer.from(output));
}
