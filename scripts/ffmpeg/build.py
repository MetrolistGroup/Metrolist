#!/usr/bin/env python3
"""Build the pinned desktop FFmpeg cache; packaging only downloads its JARs."""

import argparse
import fnmatch
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tarfile
import urllib.request
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
CONFIG = HERE / 'config.json'
LIBRARIES = ('avutil', 'swresample', 'avcodec', 'avformat', 'swscale', 'avfilter', 'avdevice')
API = re.compile(r'\b_?((?:av\w*|swr|sws)_\w+)')
BASH = os.environ.get('METROLIST_FFMPEG_BASH', 'bash')


def run(*args, cwd=None, env=None):
    print('+', *map(str, args), flush=True)
    subprocess.run(list(map(str, args)), cwd=cwd, env=env, check=True)


def config_hash():
    digest = hashlib.sha256()
    for path in (CONFIG, HERE / 'build.py', HERE / 'windows.ps1'):
        digest.update(path.name.encode() + b'\0' + path.read_bytes().replace(b'\r\n', b'\n') + b'\0')
    return digest.hexdigest()


def download(pin, directory):
    directory.mkdir(parents=True, exist_ok=True)
    path = directory / pin['url'].rsplit('/', 1)[-1]
    def valid():
        return path.is_file() and hashlib.sha256(path.read_bytes()).hexdigest() == pin['sha256']
    if not valid():
        temporary = path.with_suffix(path.suffix + '.part')
        with urllib.request.urlopen(pin['url'], timeout=120) as response, temporary.open('wb') as output:
            shutil.copyfileobj(response, output)
        if hashlib.sha256(temporary.read_bytes()).hexdigest() != pin['sha256']:
            temporary.unlink()
            raise ValueError(f'Checksum mismatch: {pin["url"]}')
        temporary.replace(path)
    assert valid(), path
    return path


def source(pin, work):
    archive = download(pin, work / 'downloads')
    destination = work / 'sources' / archive.name.split('.tar')[0]
    destination.mkdir(parents=True, exist_ok=True)
    with tarfile.open(archive) as tar:
        tar.extractall(destination, filter='data')
    directories = list(destination.iterdir())
    assert len(directories) == 1 and directories[0].is_dir(), archive
    return directories[0]


def options(config, platform):
    flags = list(config['configure'])
    for kind, names in config['components'].items():
        flags.append(f'--enable-{kind}=' + ','.join(names))
    flags.extend(config['platforms'][platform])
    return flags


def verify_components(ffmpeg, config, platform):
    # configure accepts misspelled component names with a warning and exits successfully.
    for kind, patterns in config['components'].items():
        names = subprocess.check_output([BASH, 'configure', f'--list-{kind}s'], cwd=ffmpeg, text=True).split()
        for pattern in patterns:
            if not any(fnmatch.fnmatchcase(name, pattern) for name in names):
                raise ValueError(f'Unknown FFmpeg {kind}: {pattern}')
    accelerators = subprocess.check_output([BASH, 'configure', '--list-hwaccels'], cwd=ffmpeg, text=True).split()
    for flag in config['platforms'][platform]:
        if flag.startswith('--enable-hwaccel=') and flag.split('=', 1)[1] not in accelerators:
            raise ValueError(f'Unknown FFmpeg hardware accelerator: {flag}')


def symbols(path, platform, defined):
    if platform.startswith('windows'):
        # Keep objdump's import/export evidence alongside the parsed COFF symbol lists.
        evidence = subprocess.check_output(['llvm-objdump', '-p', str(path)], text=True)
        path.with_suffix(path.suffix + '.objdump.txt').write_text(evidence)
        text = subprocess.check_output(['llvm-readobj', '--coff-exports' if defined else '--coff-imports', str(path)], text=True)
        return set(re.findall(r'(?:Name|Symbol): ((?:av\w*|swr|sws)_\w+)', text))
    flags = ['-gU' if defined else '-gu'] if platform.startswith('macosx') else ['-D', '--defined-only' if defined else '--undefined-only']
    text = subprocess.check_output(['nm', *flags, str(path)], text=True)
    return set(API.findall(text))


def verify_abi(native, platform):
    exports = set()
    for library in native.iterdir():
        if re.match(r'(lib)?(?:avutil|avcodec|avformat|avfilter|avdevice|swscale|swresample)[-.]', library.name):
            if library.is_file() and ('.so' in library.name or library.suffix in ('.dylib', '.dll')):
                exports.update(symbols(library, platform, True))
    assert exports, 'No FFmpeg public symbols found'
    missing = set()
    for library in list(native.iterdir()):
        if 'jni' in library.name and library.suffix in ('.so', '.dylib', '.dll'):
            missing.update(symbols(library, platform, False) - exports)
    if missing:
        raise ValueError('Reduced FFmpeg lost JNI imports: ' + ', '.join(sorted(missing)))
    print(f'ABI verified: {len(exports)} public symbols; all JNI FFmpeg imports resolve', flush=True)


def verify_jni(config, platform, work, jar):
    probe = work / 'FfmpegProbe.java'
    probe.write_text('''
import org.bytedeco.javacpp.Loader;
import org.bytedeco.ffmpeg.global.*;
public class FfmpegProbe {
    public static void main(String[] args) throws Exception {
        for (String library : new String[]{"avutil", "swresample", "avcodec", "avformat", "swscale", "avfilter", "avdevice"})
            Loader.load(Class.forName("org.bytedeco.ffmpeg.global." + library));
        if (!avutil.av_version_info().getString().equals(args[0]))
            throw new AssertionError("Unexpected FFmpeg version");
        for (String decoder : new String[]{"opus", "aac", "vorbis", "mp3", "flac", "alac", "pcm_s16le", "h264", "hevc", "vp8", "vp9", "libdav1d"})
            if (avcodec.avcodec_find_decoder_by_name(decoder) == null)
                throw new AssertionError("Missing decoder " + decoder);
        if (avcodec.avcodec_find_encoder_by_name("aac") == null)
            throw new AssertionError("Missing AAC encoder");
        for (String filter : new String[]{"abuffer", "abuffersink", "atempo", "asetrate", "aresample", "aformat"})
            if (avfilter.avfilter_get_by_name(filter) == null)
                throw new AssertionError("Missing filter " + filter);
        for (String muxer : new String[]{"ogg", "ipod"})
            if (avformat.av_guess_format(muxer, null, null) == null)
                throw new AssertionError("Missing muxer " + muxer);
        System.out.println("FFmpeg JNI, decoders, download muxers, AAC encoder and audio filters passed");
    }
}
''')
    classpath = os.pathsep.join([str(jar)] + [str(download(config['jars'][name], work / 'downloads'))
                                            for name in ('ffmpeg-java', 'javacpp-java')])
    run('java', f'-Dorg.bytedeco.javacpp.platform={platform}', f'-Dorg.bytedeco.javacpp.cachedir={work / "javacpp-cache"}',
        '-cp', classpath, probe, config['version'])


def windows_arm64_jni(config, install, native, downloads):
    preset = install / 'preset-include'
    preset.mkdir(exist_ok=True)
    shutil.copy2(download(config['sources']['log_callback'], downloads), preset / 'log_callback.h')
    (preset / 'msvc_unaligned_unions.h').write_text(
        '#include <stdint.h>\nunion unaligned_64 { uint64_t l; };\n'
        'union unaligned_32 { uint32_t l; };\nunion unaligned_16 { uint16_t l; };\n')
    classpath = os.pathsep.join(str(download(config['jars'][name], downloads)) for name in ('ffmpeg-java', 'javacpp-java'))
    run('java', '-cp', classpath, 'org.bytedeco.javacpp.tools.Builder', '-classpath', classpath,
        '-properties', 'windows-arm64', f'-Dplatform.includepath={install / "include"};{preset}',
        f'-Dplatform.linkpath={install / "lib"};{install / "bin"}',
        '-Dplatform.compiler.default=/Oi /O2 /EHsc /Gy /GL /MD /LD /FImsvc_unaligned_unions.h',
        '-d', native, 'org.bytedeco.ffmpeg.**')


def build(platform, work, output):
    config = json.loads(CONFIG.read_text())
    windows = platform.startswith('windows')
    macos = platform.startswith('macosx')
    work = work.resolve()
    install = work / 'install'
    install.mkdir(parents=True, exist_ok=True)
    env = os.environ.copy()
    env['PKG_CONFIG_PATH'] = str(install / 'lib/pkgconfig')
    if macos:
        env['MACOSX_DEPLOYMENT_TARGET'] = '15.0'
    ffmpeg = source(config['sources']['ffmpeg'], work)
    verify_components(ffmpeg, config, platform)
    zlib = source(config['sources']['zlib'], work)
    if windows:
        run('cmake', '-S', zlib, '-B', work / 'zlib-build', '-G', 'Ninja', '-DCMAKE_BUILD_TYPE=Release',
            '-DCMAKE_POLICY_VERSION_MINIMUM=3.5', f'-DCMAKE_INSTALL_PREFIX={install}', '-DCMAKE_INSTALL_LIBDIR=lib', env=env)
        run('cmake', '--build', work / 'zlib-build', '--target', 'install', '--parallel', '2', env=env)
        shutil.copy2(install / 'lib/zlibstatic.lib', install / 'lib/zlib.lib')
    else:
        zlib_env = dict(env, CFLAGS='-O2 -fPIC')
        run(BASH, 'configure', '--static', f'--prefix={install}', cwd=zlib, env=zlib_env)
        run('make', '-j2', 'install', cwd=zlib, env=zlib_env)
    openssl = source(config['sources']['openssl'], work)
    target = {'linux-x86_64': 'linux-x86_64', 'linux-arm64': 'linux-aarch64',
              'macosx-x86_64': 'darwin64-x86_64-cc', 'macosx-arm64': 'darwin64-arm64-cc',
              'windows-x86_64': 'VC-WIN64A', 'windows-arm64': 'VC-WIN64-ARM'}[platform]
    run('perl', 'Configure', target, f'--prefix={install}', '--libdir=lib', 'no-shared', 'no-tests',
        'no-apps', 'no-docs', 'no-module', *([] if windows else ['-fPIC']), cwd=openssl, env=env)
    make = ['nmake'] if windows else ['make', '-j2']
    run(*make, 'build_sw', cwd=openssl, env=env)
    run(*make, 'install_dev', cwd=openssl, env=env)
    if platform == 'windows-arm64':
        gaspp = source(config['sources']['gas_preprocessor'], work)
        tools = install / 'bin'
        tools.mkdir(exist_ok=True)
        shutil.copy2(gaspp / 'gas-preprocessor.pl', tools)
        (tools / 'gas-preprocessor.pl').chmod(0o755)
        env['PATH'] = str(tools) + os.pathsep + env['PATH']
    dav1d = source(config['sources']['dav1d'], work)
    run('meson', 'setup', work / 'dav1d-build', dav1d, f'--prefix={install}', '--libdir=lib',
        '--default-library=static', '--buildtype=release', '-Denable_tools=false', '-Denable_tests=false',
        '-Db_vscrt=md', env=env)
    run('meson', 'compile', '-C', work / 'dav1d-build', '-j', '2', env=env)
    run('meson', 'install', '-C', work / 'dav1d-build', env=env)
    if windows:
        # FFmpeg's MSVC flag filter maps pkg-config's -ldav1d to dav1d.lib.
        shutil.copy2(install / 'lib/libdav1d.a', install / 'lib/dav1d.lib')
        run('pkg-config.exe', '--static', '--cflags', '--libs', 'dav1d', env=env)
    if platform.startswith('linux'):
        nvcodec = source(config['sources']['nvcodec'], work)
        run('make', f'PREFIX={install}', 'install', cwd=nvcodec, env=env)
    flags = options(config, platform)
    if windows:
        flags.append('--pkg-config=pkg-config.exe')
    flags.extend([f'--prefix={install.as_posix()}', f'--extra-cflags=-I{install.as_posix()}/include' + (' -MD' if windows else ''),
                  f'--extra-ldflags={"-libpath:" if windows else "-L"}{install.as_posix()}/lib', '--pkg-config-flags=--static'])
    if macos:
        flags.append('--install-name-dir=@rpath')
    try:
        run(BASH, 'configure', *flags, cwd=ffmpeg, env=env)
    except subprocess.CalledProcessError:
        print('\n'.join((ffmpeg / 'ffbuild/config.log').read_text(errors='replace').splitlines()[-120:]), flush=True)
        raise
    run('make', '-j2', cwd=ffmpeg, env=env)
    run('make', 'install', cwd=ffmpeg, env=env)
    native = work / 'package/org/bytedeco/ffmpeg' / platform
    native.mkdir(parents=True, exist_ok=True)
    upstream = None
    if platform != 'windows-arm64':
        upstream = download(config['jars'][platform], work / 'downloads')
        with zipfile.ZipFile(upstream) as archive:
            for entry in archive.infolist():
                if entry.is_dir():
                    continue
                name = Path(entry.filename).name
                if entry.filename.startswith(f'org/bytedeco/ffmpeg/{platform}/'):
                    if 'jni' in name or name.startswith(('libwinpthread-', 'libgcc_', 'libstdc++', 'libatomic')):
                        (native / name).write_bytes(archive.read(entry))
    soname = r'(?:avutil|avcodec|avformat|avfilter|avdevice|swscale|swresample)'
    pattern = soname + r'-\d+\.dll' if windows else 'lib' + soname + (r'\.\d+\.dylib' if macos else r'\.so\.\d+')
    for library in (install / ('bin' if windows else 'lib')).iterdir():
        if re.fullmatch(pattern, library.name):
            shutil.copyfile(library, native / library.name)
    if platform == 'windows-arm64':
        windows_arm64_jni(config, install, native, work / 'downloads')
    for library in LIBRARIES:
        assert any(library in path.name and 'jni' in path.name for path in native.iterdir()), f'Missing JNI {library}'
    verify_abi(native, platform)
    for evidence in native.glob('*.objdump.txt'):
        evidence.unlink()
    output.mkdir(parents=True, exist_ok=True)
    tag = f'ffmpeg-{config["version"]}-{config_hash()}'
    jar = output / f'ffmpeg-{config["preset"]}-{platform}-{config_hash()}.jar'
    with zipfile.ZipFile(jar, 'w', compression=zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        archive.writestr('META-INF/MANIFEST.MF', 'Manifest-Version: 1.0\nMulti-Release: true\n\n')
        if upstream:
            with zipfile.ZipFile(upstream) as original:
                for entry in original.infolist():
                    if entry.is_dir() or not entry.filename.startswith('META-INF/'):
                        continue
                    if entry.filename == 'META-INF/MANIFEST.MF' or '/ffprobe/' in entry.filename or '/ffmpeg/' in entry.filename:
                        continue
                    if entry.filename.endswith(('.SF', '.DSA', '.RSA')):
                        continue
                    archive.writestr(entry.filename, original.read(entry))
        for path in sorted(native.iterdir()):
            if path.is_file() and ('.so' in path.name or path.suffix in ('.dylib', '.dll')):
                archive.write(path, path.relative_to(work / 'package').as_posix())
        for name, directory in [('ffmpeg', ffmpeg), ('zlib', zlib), ('dav1d', dav1d), ('openssl', openssl)]:
            for license in directory.glob('*'):
                if license.is_file() and (license.name.startswith(('COPYING', 'LICENSE')) or license.name == 'README'):
                    archive.write(license, f'META-INF/licenses/{name}/{license.name}')
        archive.writestr('META-INF/metrolist-ffmpeg.json', json.dumps(config, indent=2))
    verify_jni(config, platform, work, jar.resolve())
    digest = hashlib.sha256(jar.read_bytes()).hexdigest()
    (output / (jar.name + '.sha256')).write_text(f'{digest}  {jar.name}\n')
    # Keep the exact source archives and recipes beside each binary for LGPL source access.
    sources = output / (jar.stem + '-sources.zip')
    with zipfile.ZipFile(sources, 'w', zipfile.ZIP_STORED) as archive:
        for path in sorted((work / 'downloads').iterdir()):
            if '.tar.' in path.name or path.name == 'log_callback.h':
                archive.write(path, path.name)
        for path in (CONFIG, HERE / 'build.py', HERE / 'windows.ps1'):
            archive.write(path, 'recipe/' + path.name)
    (output / (sources.name + '.sha256')).write_text(f'{hashlib.sha256(sources.read_bytes()).hexdigest()}  {sources.name}\n')
    print(f'Cache release {tag}: {jar.name}, SHA-256 {digest}', flush=True)


def pin_release(directory, output):
    config = json.loads(CONFIG.read_text())
    digest = config_hash()
    tag = f'ffmpeg-{config["version"]}-{digest}'
    lines = [f'preset={config["preset"]}', f'configSha256={digest}']
    for platform in config['platforms']:
        name = f'ffmpeg-{config["preset"]}-{platform}-{digest}.jar'
        checksum = (directory / (name + '.sha256')).read_text().split()
        if len(checksum) != 2 or checksum[1] != name or not re.fullmatch('[0-9a-f]{64}', checksum[0]):
            raise ValueError(f'Invalid SHA-256 file for {platform}')
        lines += [f'{platform}.url=https://github.com/MetrolistGroup/Metrolist/releases/download/{tag}/{name}',
                  f'{platform}.sha256={checksum[0]}']
    output.write_text('\n'.join(lines) + '\n')


def verify_pins():
    config = json.loads(CONFIG.read_text())
    pins = dict(line.split('=', 1) for line in (HERE.parent / 'ffmpeg-pins.properties').read_text().splitlines() if '=' in line)
    digest = config_hash()
    tag = f'ffmpeg-{config["version"]}-{digest}'
    missing = [platform for platform in config['platforms'] if not pins.get(f'{platform}.url') or not pins.get(f'{platform}.sha256')]
    if missing:
        raise ValueError('FFmpeg cache bootstrap is incomplete: missing pins for ' + ', '.join(missing) +
                         '. Wait for build-ffmpeg-cache.yml to pass and commit the pins job output before merging.')
    if pins.get('preset') != config['preset'] or pins.get('configSha256') != digest:
        raise ValueError('FFmpeg cache pins are stale. Build the final recipe and commit the pins job output.')
    for platform in config['platforms']:
        expected = f'https://github.com/MetrolistGroup/Metrolist/releases/download/{tag}/ffmpeg-{config["preset"]}-{platform}-{digest}.jar'
        if pins[f'{platform}.url'] != expected or not re.fullmatch('[0-9a-f]{64}', pins[f'{platform}.sha256']):
            raise ValueError(f'Invalid FFmpeg cache pin for {platform}')
    print('All six FFmpeg pins match the current build recipe')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=('build', 'identity', 'pins', 'check', 'verify-pins'))
    parser.add_argument('--platform', choices=json.loads(CONFIG.read_text())['platforms'])
    parser.add_argument('--work', type=Path)
    parser.add_argument('--output', type=Path, default=ROOT / 'dist/ffmpeg')
    parser.add_argument('--checksums', type=Path)
    args = parser.parse_args()
    if args.action == 'identity':
        print(f'ffmpeg-{json.loads(CONFIG.read_text())["version"]}-{config_hash()}')
    elif args.action == 'pins':
        pin_release(args.checksums, args.output)
    elif args.action == 'verify-pins':
        verify_pins()
    elif args.action == 'check':
        config = json.loads(CONFIG.read_text())
        assert config['preset'].split('-')[0] == config['version']
        for pin in (*config['sources'].values(), *config['jars'].values()):
            assert pin['url'].startswith('https://') and re.fullmatch('[0-9a-f]{64}', pin['sha256']), pin
        assert '--disable-everything' in config['configure']
        assert '--disable-avcodec' not in config['configure']
        print('FFmpeg source pins and build configuration are valid')
    else:
        if not args.platform or not args.work:
            parser.error('build requires --platform and --work')
        build(args.platform, args.work, args.output)


if __name__ == '__main__':
    main()
