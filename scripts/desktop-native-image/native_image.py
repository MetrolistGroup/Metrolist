"""Build an opt-in native application image on its target OS and architecture."""

import argparse
import gzip
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
import zlib

from serialization_metadata import generate
from package import macos_minimum_version
from verify_linux_audio import verify_linux_audio
from toolchain import require_patched

ROOT = Path(__file__).resolve().parents[2]
METADATA = Path(__file__).parent / 'resources/META-INF/native-image/com.metrolist/desktop-experiment'


def pgo_profile(work, profile=None):
    profile = profile or Path(__file__).parent / 'pgo/default.iprof.gz'
    try:
        data = gzip.decompress(profile.read_bytes()) if profile.suffix == '.gz' else profile.read_bytes()
        document = json.loads(data)
        if not document.get('methods') or not document.get('types') or not document.get('version'):
            raise ValueError('profile contains no instrumented methods or types')
        metadata = profile.parent / 'profile.json'
        if metadata.is_file():
            provenance = json.loads(metadata.read_text())
            pin = json.loads((ROOT / 'scripts/graalvm-pins.json').read_text())['version']
            if provenance.get('graalvm') != pin:
                raise ValueError('profile predates the pinned GraalVM; regenerate it')
            if provenance.get('sha256') != hashlib.sha256(data).hexdigest():
                raise ValueError('profile checksum does not match its provenance')
            try:
                revision = subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=ROOT, text=True).strip()
            except (OSError, subprocess.CalledProcessError):
                # The revision only feeds a staleness warning; a tree without git still uses the profile.
                revision = None
            if revision is not None and provenance.get('source_revision') != revision:
                print('Warning: PGO profile comes from an earlier revision; refresh after hot-path changes', file=sys.stderr)
        else:
            print('Warning: PGO profile has no provenance; its age is unknown', file=sys.stderr)
        destination = work / 'default.iprof'
        destination.write_bytes(data)
        return destination
    except (OSError, EOFError, ValueError, AttributeError, zlib.error) as error:
        print(f'Warning: PGO profile unavailable ({error}); building without PGO', file=sys.stderr)
        return None


def host_platform():
    system = {'Linux': 'linux', 'Windows': 'windows', 'Darwin': 'macos'}[platform.system()]
    arch = {'x86_64': 'x64', 'AMD64': 'x64', 'aarch64': 'arm64', 'arm64': 'arm64'}[platform.machine()]
    return system + '-' + arch


def configurations(target, agent, experiment=False):
    system = target.split('-')[0]
    packs = [system, 'fonts', 'skiko']
    if not experiment:
        packs += ['jna']
    if system != 'linux':
        packs += ['awt', 'graphics2d']
    if system == 'windows':
        packs += ['jna-win32']
    paths = [METADATA, METADATA / 'application', METADATA / system]
    paths += [METADATA / 'nucleus' / pack for pack in packs]
    if not experiment:
        paths += [METADATA / 'wry']
    if agent and (agent / 'reachability-metadata.json').is_file():
        paths.append(agent)
    return paths


NUCLEUS_NATIVE_DIRECTORIES = {'linux-x64': 'linux-x64', 'linux-arm64': 'linux-aarch64',
                              'macos-arm64': 'darwin-aarch64', 'windows-x64': 'win32-x64'}


JAVACPP_PLATFORMS = {'linux-x64': 'linux-x86_64', 'linux-arm64': 'linux-arm64',
                     'macos-arm64': 'macosx-arm64', 'windows-x64': 'windows-x86_64'}


def platform_natives(work, target):
    # Nucleus extracts its JNI libraries from nucleus/native/<platform>/ at runtime; traces only saw linux-x64.
    # JavaCPP's loader probes these paths before the real org/bytedeco locations; unregistered probes are reported.
    directory = work / 'platform-natives'
    directory.mkdir(parents=True, exist_ok=True)
    javacpp = JAVACPP_PLATFORMS[target]
    globs = [f'nucleus/native/{NUCLEUS_NATIVE_DIRECTORIES[target]}/*',
             f'org/{javacpp}/*', f'org/{javacpp}-gpl/*', f'{javacpp}/*', f'{javacpp}-gpl/*', JAVACPP_INDEX]
    (directory / 'reachability-metadata.json').write_text(json.dumps({'resources': [{'glob': g} for g in globs]}, indent=2) + '\n')
    return directory


TARGET_NATIVE_NAMES = {'linux-x64': ('linux-x64', 'linux-x86-64', 'linux-x86_64'),
                       'linux-arm64': ('linux-arm64', 'linux-aarch64'),
                       'macos-arm64': ('macos-arm64', 'darwin-aarch64', 'macosx-arm64'),
                       'windows-x64': ('windows-x64', 'win32-x64', 'win32-x86-64', 'windows-x86_64')}
NATIVE_LIBRARY = re.compile(r'\.(so|dll|dylib|jnilib)(\.\d+)*$')
PLATFORM_NAME = re.compile(r'(linux|darwin|macos|macosx|win32|windows|freebsd|openbsd|dragonflybsd|sunos|aix)-', re.IGNORECASE)


def target_classpath(work, target):
    """Rewrite classpath.txt so JARs carry only the target's natives; resource globs would embed every platform's."""
    keep = TARGET_NATIVE_NAMES[target]
    output = work / 'target-jars'
    output.mkdir(exist_ok=True)
    entries = []
    for index, entry in enumerate(filter(None, (work / 'classpath.txt').read_text().strip().split(os.pathsep))):
        path = Path(entry)
        if path.is_file() and zipfile.is_zipfile(path):
            with zipfile.ZipFile(path) as source:
                foreign = {info.filename for info in source.infolist() if NATIVE_LIBRARY.search(info.filename)
                           and PLATFORM_NAME.search(info.filename) and not any(name in info.filename for name in keep)}
                if foreign:
                    path = output / f'{index}-{path.name}'
                    with zipfile.ZipFile(path, 'w') as copy:
                        for info in source.infolist():
                            if info.filename not in foreign:
                                copy.writestr(info, source.read(info))
        entries.append(str(path))
    (work / 'classpath.txt').write_text(os.pathsep.join(entries))


JAVACPP_INDEX = 'metrolist-javacpp-resources.txt'


def javacpp_resource_index(classpath, output):
    """Write each bundled JavaCPP resource's file name and parent/file name for JavaCppResources.java."""
    names = set()
    for entry in filter(None, classpath.split(os.pathsep)):
        path = Path(entry)
        if path.is_dir():
            files = [file.relative_to(path).as_posix() for file in path.rglob('*') if file.is_file()]
        elif zipfile.is_zipfile(path):
            with zipfile.ZipFile(path) as archive:
                files = [name for name in archive.namelist() if not name.endswith('/')]
        else:
            continue
        for name in files:
            if name.startswith('org/bytedeco/') and not name.endswith('.class'):
                names.update(['/'.join(name.split('/')[-2:]), name.rsplit('/', 1)[-1]])
    (output / JAVACPP_INDEX).write_text(''.join(name + '\n' for name in sorted(names)), encoding='utf-8')


# Nucleus's GraalVM manifest plus supportedOS: without it GetVersion reports Windows 8 (build 9200) and the
# Windows 10 startup check rejects the native executable. The JVM build inherits java.exe's manifest.
WINDOWS_MANIFEST = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<assembly xmlns="urn:schemas-microsoft-com:asm.v1" manifestVersion="1.0" xmlns:asmv3="urn:schemas-microsoft-com:asm.v3">
  <compatibility xmlns="urn:schemas-microsoft-com:compatibility.v1">
    <application>
      <supportedOS Id="{8e0f7a12-bfb3-4fe8-b9a5-48fd50a15a9a}"/>
    </application>
  </compatibility>
  <asmv3:application>
    <asmv3:windowsSettings>
      <dpiAware xmlns="http://schemas.microsoft.com/SMI/2005/WindowsSettings">true/PM</dpiAware>
      <dpiAwareness xmlns="http://schemas.microsoft.com/SMI/2016/WindowsSettings">PerMonitorV2,PerMonitor</dpiAwareness>
      <activeCodePage xmlns="http://schemas.microsoft.com/SMI/2019/WindowsSettings">UTF-8</activeCodePage>
      <longPathAware xmlns="http://schemas.microsoft.com/SMI/2016/WindowsSettings">true</longPathAware>
    </asmv3:windowsSettings>
  </asmv3:application>
</assembly>
"""


def windows_resources(work, version, rc=None):
    """Compile the manifest, icon and version info that Native Image links into Metrolist.exe."""
    directory = work / 'windows-resources'
    directory.mkdir(parents=True, exist_ok=True)
    (directory / 'metrolist.manifest').write_text(WINDOWS_MANIFEST, encoding='utf-8')
    numbers = [int(part) for part in version.split('+')[0].split('-')[0].split('.')] + [0]
    numeric = ','.join(str(part) for part in numbers[:4])
    quoted = lambda path: '"' + str(path).replace('\\', '\\\\') + '"'
    (directory / 'metrolist.rc').write_text('\n'.join([
        '#pragma code_page(65001)',
        f'1 ICON {quoted(ROOT / "desktopApp/src/desktopMain/resources/logo.ico")}',
        f'1 24 {quoted(directory / "metrolist.manifest")}',
        '1 VERSIONINFO', f'FILEVERSION {numeric}', f'PRODUCTVERSION {numeric}', 'BEGIN',
        '  BLOCK "StringFileInfo"', '  BEGIN', '    BLOCK "040904B0"', '    BEGIN',
        '      VALUE "FileDescription", "Metrolist"', f'      VALUE "FileVersion", "{version}"',
        '      VALUE "InternalName", "Metrolist"', '      VALUE "OriginalFilename", "Metrolist.exe"',
        '      VALUE "ProductName", "Metrolist"', f'      VALUE "ProductVersion", "{version}"',
        '    END', '  END', '  BLOCK "VarFileInfo"', '  BEGIN', '    VALUE "Translation", 0x0409, 0x04B0', '  END', 'END', '']),
        encoding='utf-8')
    if rc is None:
        kits = sorted(Path(os.environ.get('ProgramFiles(x86)', r'C:\Program Files (x86)'), 'Windows Kits/10/bin').glob('10.*/x64/rc.exe'))
        rc = shutil.which('rc') or (kits[-1] if kits else None)
        if rc is None:
            raise RuntimeError('rc.exe from the Windows SDK is required to build the Windows native image')
    output = directory / 'metrolist.res'
    subprocess.run([str(rc), '/nologo', '/fo', str(output), str(directory / 'metrolist.rc')], check=True)
    return output


def macos_deployment_target(graal):
    return os.environ.get('MACOSX_DEPLOYMENT_TARGET') or macos_minimum_version([graal / 'lib/libawt.dylib'])


def arguments(graal, work, output, target, experiment=False, agent=None, macos_version=None, pgo=None, instrument=False):
    windows = target.startswith('windows-')
    compiler = graal / 'bin' / ('native-image.cmd' if windows else 'native-image')
    options = [str(compiler), '-J-Xmx12g', '-J-XX:ActiveProcessorCount=4',
               f'-J-Djava.io.tmpdir={work / "native-tmp"}', '--no-fallback', '--parallelism=2',
               os.environ.get('NATIVE_IMAGE_OPTIMIZATION', '-Os') if experiment else '-Os',
               '--gc=' + (os.environ.get('NATIVE_IMAGE_GC', 'serial') if experiment else 'serial'),
               '--exact-reachability-metadata', '--enable-url-protocols=http,https',
               '--enable-native-access=ALL-UNNAMED', '-Djava.awt.headless=false',
               '-H:+AddAllCharsets', '-H:+IncludeAllLocales',
               '-H:ConfigurationFileDirectories=' + ','.join(str(p.resolve()) for p in [*configurations(target, agent, experiment), work / 'serialization-config', platform_natives(work, target)])]
    if pgo or instrument:
        # Oracle's PGO build uses O3. Keep the unprofiled release's size optimization as the control.
        options.remove(os.environ.get('NATIVE_IMAGE_OPTIMIZATION', '-Os') if experiment else '-Os')
        options += ['-O3', '--pgo-instrument' if instrument else f'--pgo={pgo}']
        # O3 needs more than the fixed 12 GB heap; scale with the runner instead.
        options[options.index('-J-Xmx12g')] = '-J-XX:MaxRAMPercentage=75'
    if target.startswith('linux-'):
        # Module opens are fixed at build time; the JVM's runtime flag does not reach the image.
        options += ['--add-opens=java.desktop/sun.awt=ALL-UNNAMED', '--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED']
    if not experiment:
        # Testers fall back like the JVM on a missing registration; CI smoke fails on any reported registration.
        options += ['-R:MaximumHeapSizePercent=25', '-R:MinHeapSize=32m', '-R:MissingRegistrationReportingMode=Warn']
        # The default x86-64-v3 / armv8.1-a target refuses to start on CPUs without AVX2 or on Raspberry Pi 4 class ARM.
        options += ['-march=compatibility']
        if windows:
            # Match Nucleus's GUI launcher while retaining Native Image's main entry point.
            options += ['-H:NativeLinkerOption=/SUBSYSTEM:WINDOWS', '-H:NativeLinkerOption=/ENTRY:mainCRTStartup']
            options += [f'-H:NativeLinkerOption={work / "windows-resources/metrolist.res"}']
        if target == 'macos-arm64':
            options += [f'-H:NativeLinkerOption=-mmacosx-version-min={macos_version or macos_deployment_target(graal)}',
                        f'-H:NativeLinkerOption={work / "macos-awt.o"}',
                        '-J--add-exports=org.graalvm.nativeimage.builder/com.oracle.svm.core.jdk=ALL-UNNAMED',
                        '--features=com.metrolist.desktop.nativeimage.MacosAwtFeature']
    main = 'com.metrolist.desktop.experiment.NativeImageMainKt' if experiment else 'com.metrolist.desktop.nativeimage.NativeDesktopMainKt'
    classpath = (work / 'classpath.txt').read_text().strip()
    classpath = str(work / 'serialization-config') + os.pathsep + classpath
    if not experiment:
        classpath = str(work / 'native-glue') + os.pathsep + classpath
    # Native Image appends .exe on Windows itself, so -o names the image without the suffix.
    return [*options, '-cp', classpath, '-o', str(output.with_suffix('') if windows else output), main]


def build(graal, work, target, experiment=False, agent=None, profile=None, instrument=False, no_pgo=False):
    if target != host_platform() or target not in ('linux-x64', 'linux-arm64', 'windows-x64', 'macos-arm64'):
        raise ValueError('Native Image must build on its supported target OS and architecture')
    if target.startswith('linux-'):
        verify_linux_audio((work / 'classpath.txt').read_text().strip().split(os.pathsep))
    target_classpath(work, target)
    generate((work / 'classpath.txt').read_text().strip().split(os.pathsep), work / 'serialization-config')
    (work / 'native-tmp').mkdir(parents=True, exist_ok=True)
    macos_version = macos_deployment_target(graal) if target == 'macos-arm64' and not experiment else None
    run_options = {'env': dict(os.environ, MACOSX_DEPLOYMENT_TARGET=macos_version)} if macos_version else {}
    pgo = pgo_profile(work, profile) if not instrument and not no_pgo and not experiment else None
    pgo_info = {'instrumented': instrument, 'applied': False, 'profile_sha256': hashlib.sha256(pgo.read_bytes()).hexdigest() if pgo else None}
    (work / 'pgo-info.json').write_text(json.dumps(pgo_info, indent=2) + '\n')
    with tempfile.TemporaryDirectory(prefix='image-build.', dir=work) as directory:
        image = Path(directory)
        name = 'metrolist' if experiment else 'Metrolist'
        output = image / (name + ('.exe' if target.startswith('windows') else ''))
        if not experiment:
            glue = work / 'native-glue'
            if glue.exists():
                shutil.rmtree(glue)
            glue.mkdir()
            sources = Path(__file__).parent / 'java'
            java = [graal / 'bin' / ('javac.exe' if target.startswith('windows') else 'javac'),
                    '--add-modules', 'org.graalvm.nativeimage', '-cp',
                    str(graal / 'lib/svm/builder/svm.jar') + os.pathsep + (work / 'classpath.txt').read_text().strip(),
                    '-d', str(glue), str(sources / 'NativeCrashLog.java'), str(sources / 'JavaCppResources.java'),
                    str(sources / ('windows' if target.startswith('windows') else 'posix') / 'NativeErrorOutput.java')]
            if macos_version:
                java += ['--add-exports', 'org.graalvm.nativeimage/org.graalvm.nativeimage.impl=ALL-UNNAMED',
                         str(sources / 'macos/MacosAwtFeature.java')]
                with (work / 'macos-stubs.log').open('w') as log:
                    subprocess.run(['clang', '-c', f'-mmacosx-version-min={macos_version}',
                                    str(Path(__file__).parent / 'macos-awt.c'), '-o', str(work / 'macos-awt.o')],
                                   check=True, stdout=log, stderr=subprocess.STDOUT, **run_options)
            javacpp_resource_index((work / 'classpath.txt').read_text().strip(), glue)
            java_args = work / 'native-javac.args'
            java_args.write_text('\n'.join(json.dumps(str(arg), ensure_ascii=False) for arg in java[1:]) + '\n', encoding='utf-8')
            with (work / 'java-glue.log').open('w') as log:
                subprocess.run([str(java[0]), '-J-Xmx512m', '@' + str(java_args)], check=True, stdout=log, stderr=subprocess.STDOUT)
        if target.startswith('windows') and not experiment:
            windows_resources(work, os.environ.get('ORG_GRADLE_PROJECT_appVersion') or next(
                line.split('=', 1)[1] for line in (ROOT / 'gradle.properties').read_text().splitlines() if line.startswith('appVersion=')))
        command = arguments(graal, work, output, target, experiment, agent, macos_version, pgo, instrument)
        argfile = work / 'native-image.args'
        argfile.write_text('\n'.join(json.dumps(arg, ensure_ascii=False) for arg in command[1:]) + '\n', encoding='utf-8')
        invocation = [sys.executable, str(Path(__file__).with_name('measure-build.py')),
                      str(work / 'builder-time.json'), command[0], '@' + str(argfile)]
        try:
            with (work / 'build.log').open('w') as log:
                subprocess.run(invocation, check=True, stdout=log, stderr=subprocess.STDOUT, **run_options)
        except subprocess.CalledProcessError:
            if pgo is None:
                raise
            print('Warning: PGO build failed; retrying without the optional profile. See build-pgo.log', file=sys.stderr)
            shutil.copy2(work / 'build.log', work / 'build-pgo.log')
            shutil.copy2(argfile, work / 'native-image-pgo.args')
            # A failed compiler may leave partial output in its destination.
            for path in image.iterdir():
                shutil.rmtree(path) if path.is_dir() else path.unlink()
            command = arguments(graal, work, output, target, experiment, agent, macos_version)
            argfile.write_text('\n'.join(json.dumps(arg, ensure_ascii=False) for arg in command[1:]) + '\n', encoding='utf-8')
            with (work / 'build.log').open('w') as log:
                subprocess.run(invocation, check=True, stdout=log, stderr=subprocess.STDOUT, **run_options)
            pgo = None
        pgo_info['applied'] = pgo is not None
        (work / 'pgo-info.json').write_text(json.dumps(pgo_info, indent=2) + '\n')
        if not output.is_file():
            raise RuntimeError('Native Image returned success without an executable')
        # Native Image emits small JVM shims. Full JDK libraries must never overwrite them.
        library = 'jawt.dll' if target.startswith('windows') else ('libjawt.dylib' if target.startswith('macos') else 'libjawt.so')
        source = graal / ('bin' if target.startswith('windows') else 'lib') / library
        if not (image / library).exists():
            shutil.copy2(source, image / library)
        freetype = graal / 'lib/libfreetype.so'
        if freetype.exists() and not (image / freetype.name).exists():
            shutil.copy2(freetype, image / freetype.name)
        (image / 'lib').mkdir(exist_ok=True)
        shutil.copy2(source, image / 'lib' / library)
        # Windows AWT reads its font configuration from java.home/lib, which is the image directory here.
        # macOS must not get these: data files inside Contents/MacOS break codesign.
        if target.startswith('windows'):
            for name in ('fontconfig.bfc', 'fontconfig.properties.src', 'psfontj2d.properties', 'psfont.properties.ja'):
                if (graal / 'lib' / name).is_file():
                    shutil.copy2(graal / 'lib' / name, image / 'lib' / name)
        if target.startswith('windows'):
            (image / 'bin').mkdir(exist_ok=True)
            shutil.copy2(source, image / 'bin' / library)
            # Metrolist.exe and the JDK DLLs link the MSVC runtime; ship GraalVM's app-local copies like the JDK does,
            # because clean Windows installs have no Visual C++ Redistributable.
            runtimes = sorted([*(graal / 'bin').glob('vcruntime*.dll'), *(graal / 'bin').glob('msvcp*.dll')])
            if not any(path.name.lower() == 'vcruntime140_1.dll' for path in runtimes):
                raise RuntimeError('GraalVM bin is missing the MSVC runtime DLLs the Windows image needs')
            for runtime in runtimes:
                shutil.copy2(runtime, image / runtime.name)
        resources = work / 'resources'
        if resources.exists():
            shutil.copytree(resources, image / 'resources')
        target_dir = work / 'image'
        backup = work / 'image.previous'
        if backup.exists():
            shutil.rmtree(backup)
        if target_dir.exists():
            target_dir.rename(backup)
        try:
            image.rename(target_dir)
        except OSError:
            if backup.exists():
                backup.rename(target_dir)
            raise
        if backup.exists():
            shutil.rmtree(backup)
        # TemporaryDirectory owns the old path, which has moved into the published image.


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--work', type=Path, default=Path('/tmp/r6-native-image'))
    parser.add_argument('--graalvm', type=Path, default=Path(os.environ.get('GRAALVM_HOME', '/mnt/work/tools/graalvm-25')))
    parser.add_argument('--platform', default=host_platform())
    parser.add_argument('--experiment', action='store_true')
    parser.add_argument('--agent', type=Path)
    pgo = parser.add_mutually_exclusive_group()
    pgo.add_argument('--pgo-profile', type=Path, help='Use this .iprof or .iprof.gz instead of the checked-in profile')
    pgo.add_argument('--pgo-instrument', action='store_true', help='Build an instrumented image for CI training')
    pgo.add_argument('--no-pgo', action='store_true', help='Build the unprofiled Os control')
    parser.add_argument('--inside-scope', action='store_true', help=argparse.SUPPRESS)
    args = parser.parse_args()
    args.work = args.work.resolve(); args.graalvm = args.graalvm.resolve()
    require_patched(args.graalvm)
    args.work.mkdir(parents=True, exist_ok=True)
    (args.work / 'builder-time.json').unlink(missing_ok=True)
    (args.work / 'build.log').write_text('')
    (args.work / 'java-glue.log').unlink(missing_ok=True)
    (args.work / 'build-pgo.log').unlink(missing_ok=True)
    (args.work / 'native-image-pgo.args').unlink(missing_ok=True)
    if sys.platform == 'linux' and not args.inside_scope:
        import fcntl
        with open('/tmp/metrolist-gradle.lock', 'w') as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            # The cap protects shared hosts; dedicated CI runners give PGO builds their full memory.
            memory_max = 'infinity' if os.environ.get('GITHUB_ACTIONS') == 'true' else '16G'
            command = ['systemd-run', '--user', '--scope', '--quiet', '-p', f'MemoryMax={memory_max}',
                       '-p', 'MemorySwapMax=2G', '-p', 'CPUWeight=50', sys.executable,
                       str(Path(__file__).resolve()), *sys.argv[1:], '--inside-scope']
            subprocess.run(command, check=True)
    else:
        build(args.graalvm, args.work, args.platform, args.experiment, args.agent,
              args.pgo_profile.resolve() if args.pgo_profile else None, args.pgo_instrument, args.no_pgo)


if __name__ == '__main__':
    try:
        main()
    except subprocess.CalledProcessError as error:
        sys.exit(error.returncode)
