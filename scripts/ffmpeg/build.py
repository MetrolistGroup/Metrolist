#!/usr/bin/env python3
"""Build and probe the minimal desktop FFmpeg natives for the Actions cache."""

import argparse
import fnmatch
import hashlib
import json
import os
import platform as host_platform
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
SYSTEM_AUDIO = ('libasound.so*', 'libpulse*.so*', 'libjack*.so*', 'libpipewire-*.so*', 'libspa-*.so*')
# The reduced decoder/device set omits the legacy Broadcom/MMAL components.
REMOVED_COMPONENT_LIBRARIES = {'libvchiq_arm.so', 'libvcos.so', 'libbcm_host.so'}


def linux_extra_library(name):
    return re.search(r'\.so(?:\.\d+)*$', name) and not re.match(
        r'lib(?:jni)?(?:avutil|swresample|avcodec|avformat|swscale|avfilter|avdevice)[.-]', name)


def upstream_linux_extras(archive, platform):
    return {Path(name).name for name in archive.namelist()
            if name.startswith(f'org/bytedeco/ffmpeg/{platform}/') and linux_extra_library(Path(name).name)
            and Path(name).name not in REMOVED_COMPONENT_LIBRARIES
            and not any(fnmatch.fnmatchcase(Path(name).name, pattern) for pattern in SYSTEM_AUDIO)}


def run(*args, cwd=None, env=None):
    print('+', *map(str, args), flush=True)
    subprocess.run(list(map(str, args)), cwd=cwd, env=env, check=True)


def config_hash():
    digest = hashlib.sha256()
    for path in (CONFIG, HERE / 'build.py', HERE / 'windows.ps1'):
        digest.update(path.name.encode() + b'\0' + path.read_bytes().replace(b'\r\n', b'\n') + b'\0')
    return digest.hexdigest()


def write_archive(path, entries, compression):
    with zipfile.ZipFile(path, 'w') as archive:
        for name in sorted(entries, key=lambda name: (name != 'META-INF/MANIFEST.MF', name)):
            entry = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            entry.create_system = 3
            entry.external_attr = 0o100644 << 16
            archive.writestr(entry, entries[name], compress_type=compression,
                             compresslevel=9 if compression == zipfile.ZIP_DEFLATED else None)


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


def verify_macos_dependencies(native, deployment_target):
    def version(value):
        parts = tuple(map(int, value.split('.')))
        return parts + (0,) * max(0, 3 - len(parts))

    libraries = {path.name: path for path in native.glob('*.dylib')}
    target = version(deployment_target)
    exports = {}
    for name, path in libraries.items():
        commands = subprocess.check_output(['otool', '-l', str(path)], text=True)
        versions = []
        for command in commands.split('Load command '):
            if 'cmd LC_BUILD_VERSION\n' in command or 'cmd LC_VERSION_MIN_MACOSX\n' in command:
                match = re.search(r'\b(?:minos|version) ([0-9.]+)', command)
                if match:
                    versions.append(version(match[1]))
            if 'cmd LC_RPATH\n' in command:
                match = re.search(r'\bpath (\S+)', command)
                if not match or match[1].startswith('/'):
                    raise ValueError(f'{name} has an invalid or absolute runtime search path: {match[1] if match else command}')
        if not versions or max(versions) > target:
            raise ValueError(f'{name} does not target macOS {deployment_target} or older: {versions}')
        output = subprocess.check_output(['dyld_info', '-exports', str(path)], text=True)
        exports[name] = set(re.findall(r'\s(_[A-Za-z0-9_]+)(?:\s|$)', output))
    for name, path in libraries.items():
        if not name.startswith('libjni'):
            continue
        imports = subprocess.check_output(['nm', '-m', str(path)], text=True)
        bindings = re.findall(r'\bexternal (_\w+) \(from (lib(?:av\w+|sw\w+)\.\d+)\)', imports)
        if not bindings:
            raise ValueError(f'{name}: no FFmpeg library bindings found')
        for symbol, library in bindings:
            dependency = library + '.dylib'
            if dependency not in exports or symbol not in exports[dependency]:
                raise ValueError(f'{name}: {symbol} is not exported by {dependency}')
    print(f'macOS deployment target and JNI library bindings verified: {deployment_target}', flush=True)


def verify_linux_dependencies(native, upstream, platform, work):
    def needed(path):
        output = subprocess.check_output(['readelf', '-d', str(path)], text=True)
        return set(re.findall(r'Shared library: \[([^\]]+)\]', output))

    def glibc_floor(path):
        output = subprocess.check_output(['readelf', '--version-info', str(path)], text=True)
        return max((tuple(map(int, version.split('.'))) for version in re.findall(r'GLIBC_([0-9.]+)', output)), default=(0,))

    baseline = work / 'upstream-needed'
    baseline.mkdir(exist_ok=True)
    with zipfile.ZipFile(upstream) as original:
        expected_bundled = upstream_linux_extras(original, platform)
        actual_bundled = {path.name for path in native.iterdir() if linux_extra_library(path.name)}
        if actual_bundled != expected_bundled:
            raise ValueError(f'Linux bundled libraries differ from upstream: expected {expected_bundled}, found {actual_bundled}')
        for library in sorted(native.iterdir()):
            if not library.is_file() or '.so' not in library.name:
                continue
            entry = f'org/bytedeco/ffmpeg/{platform}/{library.name}'
            path = baseline / library.name
            path.write_bytes(original.read(entry))
            expected = needed(path)
            actual = needed(library)
            extra = actual - expected
            if extra:
                raise ValueError(f'Linux DT_NEEDED expanded for {library.name}: ' + ', '.join(sorted(extra)))
            if glibc_floor(library) > glibc_floor(path):
                raise ValueError(f'Linux GLIBC floor expanded for {library.name}')
            print(f'{library.name} DT_NEEDED matches upstream: ' + ', '.join(sorted(actual)), flush=True)


def verify_jni(config, platform, work, jar):
    https_args = []
    if platform.startswith('linux'):
        keystore = work / 'https-probe.p12'
        certificate = work / 'https-probe.pem'
        keystore.unlink(missing_ok=True)
        run('keytool', '-genkeypair', '-alias', 'localhost', '-keyalg', 'RSA', '-storetype', 'PKCS12',
            '-keystore', keystore, '-storepass', 'changeit', '-keypass', 'changeit',
            '-dname', 'CN=localhost', '-ext', 'SAN=ip:127.0.0.1', '-validity', '2', '-noprompt')
        run('keytool', '-exportcert', '-alias', 'localhost', '-keystore', keystore,
            '-storepass', 'changeit', '-rfc', '-file', certificate)
        https_args = [keystore, certificate, ROOT / 'shared/src/desktopTest/resources/ffmpeg/aac-140.m4a']
    probe = work / 'FfmpegProbe.java'
    probe.write_text('''
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Arrays;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import org.bytedeco.javacpp.Loader;
import org.bytedeco.ffmpeg.avformat.AVIOContext;
import org.bytedeco.ffmpeg.avutil.AVDictionary;
import org.bytedeco.ffmpeg.global.*;
public class FfmpegProbe {
    private static void httpsSmoke(String keystore, String certificate, String fixture) throws Exception {
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(Path.of(keystore))) {
            keys.load(input, "changeit".toCharArray());
        }
        KeyManagerFactory managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        managers.init(keys, "changeit".toCharArray());
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(managers.getKeyManagers(), null, null);
        byte[] expected = Files.readAllBytes(Path.of(fixture));
        HttpsServer server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(tls));
        server.createContext("/audio.m4a", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(200, expected.length);
                exchange.getResponseBody().write(expected);
            }
        });
        AVIOContext input = new AVIOContext(null);
        AVDictionary options = new AVDictionary(null);
        try {
            server.start();
            avutil.av_dict_set(options, "tls_verify", "1", 0);
            avutil.av_dict_set(options, "ca_file", certificate, 0);
            avutil.av_dict_set(options, "rw_timeout", "5000000", 0);
            String url = "https://127.0.0.1:" + server.getAddress().getPort() + "/audio.m4a";
            int result = avformat.avio_open2(input, url, avformat.AVIO_FLAG_READ, null, options);
            if (result < 0) throw new AssertionError("FFmpeg HTTPS open failed: " + result);
            byte[] actual = new byte[expected.length];
            if (avformat.avio_read(input, actual, actual.length) != actual.length || !Arrays.equals(expected, actual))
                throw new AssertionError("FFmpeg HTTPS media bytes differ");
        } finally {
            if (!input.isNull()) avformat.avio_closep(input);
            avutil.av_dict_free(options);
            server.stop(0);
        }
        System.out.println("FFmpeg HTTPS media read with certificate verification passed");
    }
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
        if (args.length == 4) httpsSmoke(args[1], args[2], args[3]);
        System.out.println("FFmpeg JNI, decoders, download muxers, AAC encoder and audio filters passed");
    }
}
''')
    classpath = os.pathsep.join([str(jar)] + [str(download(config['jars'][name], work / 'downloads'))
                                            for name in ('ffmpeg-java', 'javacpp-java')])
    run('java', '--enable-native-access=ALL-UNNAMED', '--sun-misc-unsafe-memory-access=allow',
        f'-Dorg.bytedeco.javacpp.platform={platform}', f'-Dorg.bytedeco.javacpp.cachedir={work / "javacpp-cache"}',
        '-cp', classpath, probe, config['version'], *https_args)


def build_jni(config, platform, install, native, downloads, env):
    preset = install / 'preset-include'
    preset.mkdir(exist_ok=True)
    shutil.copy2(download(config['sources']['log_callback'], downloads), preset / 'log_callback.h')
    classpath = os.pathsep.join(str(download(config['jars'][name], downloads)) for name in ('ffmpeg-java', 'javacpp-java'))
    includes = os.pathsep.join(str(path) for path in (install / 'include', preset))
    flags = []
    if platform == 'windows-arm64':
        (preset / 'msvc_unaligned_unions.h').write_text(
            '#include <stdint.h>\nunion unaligned_64 { uint64_t l; };\n'
            'union unaligned_32 { uint32_t l; };\nunion unaligned_16 { uint16_t l; };\n')
        links = os.pathsep.join(str(path) for path in (install / 'lib', install / 'bin'))
        flags.extend([f'-Dplatform.linkpath={links}',
                      '-Dplatform.compiler.default=/Oi /O2 /EHsc /Gy /GL /MD /LD /FImsvc_unaligned_unions.h'])
    else:
        # JavaCPP adds linkpath directories to the dylib's runtime rpath; only the compiler needs this build path.
        env = dict(env)
        env['LIBRARY_PATH'] = os.pathsep.join(filter(None, (str(install / 'lib'), env.get('LIBRARY_PATH'))))
    run('java', '-cp', classpath, 'org.bytedeco.javacpp.tools.Builder', '-classpath', classpath,
        '-properties', platform, f'-Dplatform.includepath={includes}', *flags,
        '-d', native, 'org.bytedeco.ffmpeg.**', env=env)


def build(platform, work, output):
    config = json.loads(CONFIG.read_text())
    windows = platform.startswith('windows')
    macos = platform.startswith('macosx')
    work = work.resolve()
    install = work / 'install'
    install.mkdir(parents=True, exist_ok=True)
    env = os.environ.copy()
    env['PKG_CONFIG_PATH'] = str(install / 'lib/pkgconfig')
    meson_cross = []
    if macos:
        env['MACOSX_DEPLOYMENT_TARGET'] = '14.0'
        arch = 'arm64' if platform == 'macosx-arm64' else 'x86_64'
        env['CC'] = f'clang -arch {arch}'
        env['CXX'] = f'clang++ -arch {arch}'
        if host_platform.machine() != arch:
            cross = work / 'macos-cross.ini'
            cross.write_text(f"""[binaries]
c = ['clang', '-arch', '{arch}']
cpp = ['clang++', '-arch', '{arch}']
ar = 'ar'
strip = 'strip'
[host_machine]
system = 'darwin'
cpu_family = '{'aarch64' if arch == 'arm64' else arch}'
cpu = '{arch}'
endian = 'little'
[properties]
needs_exe_wrapper = false
""")
            meson_cross = ['--cross-file', str(cross)]
    ffmpeg = source(config['sources']['ffmpeg'], work)
    verify_components(ffmpeg, config, platform)
    zlib = source(config['sources']['zlib'], work)
    if windows:
        run('cmake', '-S', zlib, '-B', work / 'zlib-build', '-G', 'Ninja', '-DCMAKE_BUILD_TYPE=Release',
            '-DZLIB_BUILD_SHARED=OFF', '-DZLIB_BUILD_TESTING=OFF',
            f'-DCMAKE_INSTALL_PREFIX={install}', '-DCMAKE_INSTALL_LIBDIR=lib', env=env)
        run('cmake', '--build', work / 'zlib-build', '--target', 'install', '--parallel', '2', env=env)
        shutil.copy2(install / 'lib/libzs.lib', install / 'lib/zlib.lib')
    else:
        zlib_env = dict(env, CFLAGS='-O2 -fPIC')
        run(BASH, 'configure', '--static', f'--prefix={install}', cwd=zlib, env=zlib_env)
        run('make', '-j2', 'install', cwd=zlib, env=zlib_env)
    openssl = None
    if not windows:
        openssl = source(config['sources']['openssl'], work)
        target = {'linux-x86_64': 'linux-x86_64', 'linux-arm64': 'linux-aarch64',
                  'macosx-x86_64': 'darwin64-x86_64-cc', 'macosx-arm64': 'darwin64-arm64-cc'}[platform]
        run('perl', 'Configure', target, f'--prefix={install}', '--libdir=lib', 'no-shared', 'no-tests',
            'no-apps', 'no-docs', 'no-module', '-fPIC', cwd=openssl, env=env)
        run('make', '-j2', 'build_sw', cwd=openssl, env=env)
        run('make', '-j2', 'install_dev', cwd=openssl, env=env)
    if platform == 'windows-arm64':
        gaspp = source(config['sources']['gas_preprocessor'], work)
        tools = install / 'bin'
        tools.mkdir(exist_ok=True)
        shutil.copy2(gaspp / 'gas-preprocessor.pl', tools)
        (tools / 'gas-preprocessor.pl').chmod(0o755)
        env['PATH'] = str(tools) + os.pathsep + env['PATH']
    dav1d = source(config['sources']['dav1d'], work)
    # dav1d supports clang-cl atomics and native ARM assembly on current MSVC SDKs.
    dav1d_env = dict(env, CC='clang-cl --target=aarch64-pc-windows-msvc') if platform == 'windows-arm64' else env
    run('meson', 'setup', work / 'dav1d-build', dav1d, f'--prefix={install}', '--libdir=lib',
        '--default-library=static', '--buildtype=release', '-Denable_tools=false', '-Denable_tests=false',
        '-Db_vscrt=md', *meson_cross, env=dav1d_env)
    run('meson', 'compile', '-C', work / 'dav1d-build', '-j', '2', env=dav1d_env)
    run('meson', 'install', '-C', work / 'dav1d-build', env=dav1d_env)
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
        # configure ignores CC/CXX from the environment; pass them so x86_64 builds on Apple Silicon target x86_64.
        flags.extend(['--install-name-dir=@rpath', f'--cc={env["CC"]}', f'--cxx={env["CXX"]}'])
        if host_platform.machine() != arch:
            flags.extend(['--enable-cross-compile', '--target-os=darwin'])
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
    upstream_notices = {}
    if platform != 'windows-arm64':
        upstream = download(config['jars'][platform], work / 'downloads')
        with zipfile.ZipFile(upstream) as archive:
            extras = upstream_linux_extras(archive, platform) if platform.startswith('linux') else set()
            for entry in archive.infolist():
                if entry.is_dir():
                    continue
                name = Path(entry.filename).name
                if entry.filename.startswith(f'org/bytedeco/ffmpeg/{platform}/'):
                    upstream_native = 'jni' in name or name.startswith(('libwinpthread-', 'libgcc_', 'libstdc++', 'libatomic'))
                    if (not macos and upstream_native) or name in extras:
                        (native / name).write_bytes(archive.read(entry))
                    if any(token in name.lower() for token in ('license', 'copying', 'copyright', 'notice')):
                        upstream_notices[entry.filename] = archive.read(entry)
    soname = r'(?:avutil|avcodec|avformat|avfilter|avdevice|swscale|swresample)'
    pattern = soname + r'-\d+\.dll' if windows else 'lib' + soname + (r'\.\d+\.dylib' if macos else r'\.so\.\d+')
    for library in (install / ('bin' if windows else 'lib')).iterdir():
        if re.fullmatch(pattern, library.name):
            shutil.copyfile(library, native / library.name)
    if platform == 'windows-arm64' or macos:
        build_jni(config, platform, install, native, work / 'downloads', env)
    for library in LIBRARIES:
        assert any(library in path.name and 'jni' in path.name for path in native.iterdir()), f'Missing JNI {library}'
    verify_abi(native, platform)
    if macos:
        verify_macos_dependencies(native, env['MACOSX_DEPLOYMENT_TARGET'])
    if platform.startswith('linux'):
        verify_linux_dependencies(native, upstream, platform, work)
    for evidence in native.glob('*.objdump.txt'):
        evidence.unlink()
    output.mkdir(parents=True, exist_ok=True)
    jar = output / f'ffmpeg-{config["preset"]}-{platform}-{config_hash()}.jar'
    entries = {'META-INF/MANIFEST.MF': b'Manifest-Version: 1.0\nMulti-Release: true\n\n'}
    entries.update(upstream_notices)
    if upstream:
        with zipfile.ZipFile(upstream) as original:
            for entry in original.infolist():
                if entry.is_dir() or not entry.filename.startswith('META-INF/'):
                    continue
                if entry.filename == 'META-INF/MANIFEST.MF' or (entry.filename.startswith('META-INF/native-image/') and
                    ('/ffprobe/' in entry.filename or '/ffmpeg/' in entry.filename)):
                    continue
                if entry.filename.endswith(('.SF', '.DSA', '.RSA')):
                    continue
                entries[entry.filename] = original.read(entry)
    for path in sorted(native.iterdir()):
        if path.is_file() and ('.so' in path.name or path.suffix in ('.dylib', '.dll')):
            entries[path.relative_to(work / 'package').as_posix()] = path.read_bytes()
    for name, directory in [('ffmpeg', ffmpeg), ('zlib', zlib), ('dav1d', dav1d), ('openssl', openssl)]:
        if directory is None:
            continue
        for license in directory.glob('*'):
            if license.is_file() and (license.name.startswith(('COPYING', 'LICENSE')) or license.name == 'README'):
                entries[f'META-INF/licenses/{name}/{license.name}'] = license.read_bytes()
    entries['META-INF/metrolist-ffmpeg.json'] = json.dumps(config, indent=2).encode()
    write_archive(jar, entries, zipfile.ZIP_DEFLATED)
    verify_jni(config, platform, work, jar.resolve())
    digest = hashlib.sha256(jar.read_bytes()).hexdigest()
    (output / (jar.name + '.sha256')).write_text(f'{digest}  {jar.name}\n')
    # Keep the exact source archives and recipes beside each binary for LGPL source access.
    sources = output / (jar.stem + '-sources.zip')
    entries = {path.name: path.read_bytes() for path in (work / 'downloads').iterdir()
               if '.tar.' in path.name or path.name == 'log_callback.h'}
    for path in (CONFIG, HERE / 'build.py', HERE / 'windows.ps1'):
        entries['recipe/' + path.name] = path.read_bytes().replace(b'\r\n', b'\n')
    write_archive(sources, entries, zipfile.ZIP_STORED)
    (output / (sources.name + '.sha256')).write_text(f'{hashlib.sha256(sources.read_bytes()).hexdigest()}  {sources.name}\n')
    print(f'Built {jar.name}, SHA-256 {digest}', flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=('build', 'check'))
    parser.add_argument('--platform', choices=json.loads(CONFIG.read_text())['platforms'])
    parser.add_argument('--work', type=Path)
    parser.add_argument('--output', type=Path, default=ROOT / 'dist/ffmpeg')
    args = parser.parse_args()
    if args.action == 'check':
        config = json.loads(CONFIG.read_text())
        # Permit the reviewed 8.1.4 patch update while retaining the preset's library ABI.
        assert config['preset'].split('-')[0] == config['version'] or (
            config['preset'] == '8.1.2-1.5.14' and config['version'] == '8.1.4'
        ), 'FFmpeg source version requires a compatible JavaCPP preset'
        for pin in (*config['sources'].values(), *config['jars'].values()):
            assert pin['url'].startswith('https://') and re.fullmatch('[0-9a-f]{64}', pin['sha256']), pin
        assert '--disable-everything' in config['configure']
        assert '--disable-avcodec' not in config['configure']
        assert re.fullmatch(r'ubuntu:22\.04@sha256:[0-9a-f]{64}', config['linuxImage'])
        print('FFmpeg source pins and build configuration are valid')
    else:
        if not args.platform or not args.work:
            parser.error('build requires --platform and --work')
        build(args.platform, args.work, args.output)


if __name__ == '__main__':
    main()
