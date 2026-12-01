"""Train and compare native PGO images in CI using the existing isolated experiment runner."""

import argparse
from datetime import datetime, timezone
import fcntl
import gzip
import hashlib
import json
import os
from pathlib import Path
import platform
import shutil
from statistics import mean
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
RUNNER = Path(__file__).with_name('run.py')


def run_one(work, image, name, profile, media=None, training=False):
    command = ['systemd-run', '--user', '--scope', '--quiet',
               '-p', 'MemoryMax=2G', '-p', 'MemorySwapMax=0', '-p', 'CPUWeight=50',
               sys.executable, str(RUNNER), 'native', '--work', str(work), '--name', name,
               '--profile', profile, '--native-image', str(image), '--seconds', '75' if media else '40']
    if media:
        command += ['--media', str(media)]
    if training:
        command += ['--train-navigation', '--pgo-dump', str(work / 'default.iprof')]
    directory = work / name
    evidence = work / 'evidence/pgo' / name
    try:
        with (work / f'{name}.driver.log').open('w') as log:
            completed = subprocess.run(command, stdout=log, stderr=subprocess.STDOUT, timeout=180)
    finally:
        evidence.mkdir(parents=True, exist_ok=True)
        for relative in ('result.json', 'first-paint.png', 'final.png', 'stdout.log', 'weston.log',
                         'xwayland.log', 'audio/server.log', 'audio/links.log'):
            path = directory / relative
            if path.is_file():
                target = evidence / relative
                target.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(path, target)
        shutil.copy2(work / f'{name}.driver.log', evidence / 'driver.log')
        pid = directory / 'pid'
        if pid.is_file():
            crash_log = work / 'profiles' / profile / f'state/metrolist/logs/native_err_pid{pid.read_text().strip()}.log'
            if crash_log.is_file():
                shutil.copy2(crash_log, evidence / 'native-stderr.log')
    if completed.returncode:
        raise RuntimeError(f'{name} failed; see {work / (name + ".driver.log")}')
    return json.loads((directory / 'result.json').read_text())


def train(work, media):
    run_one(work, work / 'image/Metrolist', 'pgo-training', 'pgo-training', media, training=True)
    raw = (work / 'default.iprof').read_bytes()
    profile = json.loads(raw)
    if not profile.get('methods') or not profile.get('types'):
        raise ValueError('Training produced an empty profile')
    output = work / 'pgo'
    output.mkdir()
    (output / 'default.iprof.gz').write_bytes(gzip.compress(raw, mtime=0))
    pins = json.loads((ROOT / 'scripts/graalvm-pins.json').read_text())
    provenance = {
        'source_revision': subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=ROOT, text=True).strip(),
        'graalvm': pins['version'], 'platform': 'linux-x64',
        'generated_at': datetime.now(timezone.utc).isoformat(),
        'sha256': hashlib.sha256(raw).hexdigest(),
        'run_url': (f"{os.environ['GITHUB_SERVER_URL']}/{os.environ['GITHUB_REPOSITORY']}/actions/runs/{os.environ['GITHUB_RUN_ID']}"
                    if all(k in os.environ for k in ('GITHUB_SERVER_URL', 'GITHUB_REPOSITORY', 'GITHUB_RUN_ID')) else None),
        'workload': 'guest startup, Home, Library, Search, expanded player, lyrics and local stereo Opus playback',
    }
    (output / 'profile.json').write_text(json.dumps(provenance, indent=2) + '\n')


def summarize_run(result, playback):
    start, end = (40, 70) if playback else (15, 35)
    samples = [sample for sample in result['samples'] if start <= sample['time'] - result['launch_monotonic'] <= end]
    # Coverage of the window matters, not the count: slow sampling calls stretch the one-second cadence.
    if len(samples) < 2 or samples[0]['time'] - result['launch_monotonic'] > start + 2 or \
            samples[-1]['time'] - result['launch_monotonic'] < end - 2:
        raise ValueError('Observations do not cover the fixed measurement window')
    first, last = samples[0], samples[-1]
    elapsed = last['time'] - first['time']
    cpu = 0
    for previous, current in zip(samples, samples[1:]):
        previous_cpu = {(entry['pid'], entry['start_ticks']): entry['cpu_seconds'] for entry in previous['tree']['processes']}
        cpu += sum(entry['cpu_seconds'] - previous_cpu.get((entry['pid'], entry['start_ticks']), 0)
                   for entry in current['tree']['processes'])
    return {'first_paint_seconds': result['first_paint_seconds'], 'observed_seconds': elapsed,
            'cpu_seconds': cpu, 'cpu_seconds_per_30s': cpu / elapsed * 30,
            'rss_mib': mean(sample['tree']['total']['rss_kib'] for sample in samples) / 1024,
            'pss_mib': mean(sample['tree']['total']['pss_kib'] for sample in samples) / 1024}


def measure(work, media):
    info = json.loads((work / 'pgo-info.json').read_text())
    if not info['applied']:
        raise ValueError('The optimized build fell back to Os; refusing to label it PGO')
    profile_info = json.loads((work / 'pgo/profile.json').read_text())
    if info['profile_sha256'] != profile_info['sha256']:
        raise ValueError('The optimized build used a different profile than the one being reported')
    images = {'baseline': work / 'baseline-image/Metrolist', 'pgo': work / 'image/Metrolist'}
    runs = []
    profile_name = 'pgo-comparison'
    profile = work / 'profiles' / profile_name

    def observe(variant, cache, playback=False):
        if cache != 'warm' and profile.exists():
            shutil.rmtree(profile)
        name = f'pgo-{len(runs) + 1:02d}-{variant}-{cache}'
        result = run_one(work, images[variant], name, profile_name, media if playback else None)
        runs.append({'variant': variant, 'cache': cache, **summarize_run(result, playback)})

    for order in (('baseline', 'pgo'), ('pgo', 'baseline')):
        for variant in order:
            observe(variant, 'cold')
            observe(variant, 'warm')
    for order in (('pgo', 'baseline'), ('baseline', 'pgo')):
        for variant in order:
            observe(variant, 'playback', playback=True)
    summaries = {}
    for variant, image in images.items():
        selected = [run for run in runs if run['variant'] == variant]
        playing = [run for run in selected if run['cache'] == 'playback']
        summaries[variant] = {
            'cold_first_paint_seconds': mean(run['first_paint_seconds'] for run in selected if run['cache'] == 'cold'),
            'warm_first_paint_seconds': mean(run['first_paint_seconds'] for run in selected if run['cache'] == 'warm'),
            'playback_cpu_seconds_per_30s': mean(run['cpu_seconds_per_30s'] for run in playing),
            'playback_rss_mib': mean(run['rss_mib'] for run in playing),
            'binary_bytes': image.stat().st_size,
        }
    deltas = {key: 100 * (value / summaries['baseline'][key] - 1) if summaries['baseline'][key] else None
              for key, value in summaries['pgo'].items()}
    result = {'status': 'measured', 'profile': profile_info,
              'host': platform.uname()._asdict(), 'baseline_options': ['-Os', '--gc=serial', '-march=compatibility'],
              'pgo_options': ['-O3', '--pgo=default.iprof', '--gc=serial', '-march=compatibility'],
              'method': 'two alternating cold/warm pairs and two local-playback pairs; software rendering; '
                        '32/384 MiB heap; 1-second process-tree samples at 15-35s idle and 40-70s playback; '
                        'CPU normalized to 30 seconds from the observed interval; OS page cache not flushed',
              'summary': summaries, 'delta_percent': deltas, 'runs': runs}
    evidence = work / 'evidence/pgo'
    (evidence / 'results.json').write_text(json.dumps(result, indent=2) + '\n')
    rows = [('Cold first paint, s', 'cold_first_paint_seconds'), ('Warm first paint, s', 'warm_first_paint_seconds'),
            ('Playback CPU, seconds per 30 s', 'playback_cpu_seconds_per_30s'), ('Playback RSS, MiB', 'playback_rss_mib'),
            ('Executable, bytes', 'binary_bytes')]
    lines = [f"Measured on Linux x64 in [CI]({result['profile']['run_url']}) at `{result['profile']['source_revision']}`.",
             '', '| Metric | Os control | O3 with PGO | Change |', '| --- | --- | --- | --- |']
    for label, key in rows:
        delta = f'{deltas[key]:+.2f}%' if deltas[key] is not None else 'Undefined, zero baseline'
        lines.append(f"| {label} | {summaries['baseline'][key]:.3f} | {summaries['pgo'][key]:.3f} | {delta} |")
    lines += ['', 'Lower is better for every row. This compares the shipped Os control with O3 plus PGO, '
              'so it measures both changes together. Software-rendering and hosted-runner noise limit the result.']
    if any(value is not None and value >= 0 for value in deltas.values()):
        lines += ['', 'PGO did not improve every metric. Review the regressions before enabling this profile.']
    report = '\n'.join(lines) + '\n'
    (evidence / 'results.md').write_text(report)
    # Upload reviewable documentation with the measurements; only a human commits the profile and results.
    doc = ROOT / 'docs/desktop-native-image.md'
    before, remainder = doc.read_text().split('<!-- pgo-results:start -->', 1)
    _, after = remainder.split('<!-- pgo-results:end -->', 1)
    (evidence / doc.name).write_text(before + '<!-- pgo-results:start -->\n\n' + report + '\n<!-- pgo-results:end -->' + after)
    results_doc = ROOT / 'docs/desktop-native-image-results.json'
    recorded = json.loads(results_doc.read_text())
    recorded['pgo'] = result
    (evidence / results_doc.name).write_text(json.dumps(recorded, indent=2) + '\n')
    print(report)
    summary = os.environ.get('GITHUB_STEP_SUMMARY')
    if summary:
        with open(summary, 'a') as output:
            output.write(report)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=('train', 'measure'))
    parser.add_argument('--work', type=Path, required=True)
    parser.add_argument('--media', type=Path, required=True)
    args = parser.parse_args()
    work = args.work.resolve()
    if work == Path('/tmp') or not work.is_relative_to('/tmp') or not args.media.is_file():
        parser.error('Use a dedicated work directory under /tmp and an existing local audio file')
    with open('/tmp/metrolist-gradle.lock', 'w') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        (train if args.action == 'train' else measure)(work, args.media.resolve())


if __name__ == '__main__':
    main()
