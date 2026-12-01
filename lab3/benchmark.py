#!/usr/bin/env python3
"""Build stage 1 benchmark plots in plots/ (Linux, Matplotlib)."""

import argparse
import os
import re
import subprocess
from pathlib import Path
from statistics import median

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt


ROOT = Path(__file__).resolve().parent
QUERIES = (1, 2, 6, 11)
HEAVY_QUERY = QUERIES[0]
WARMUPS = 2
REPEATS = 5
DEFAULT_THRESHOLDS = (10, 100, 10000)
# The largest group has threshold - 1 flights because ForkJoin uses a strict comparison.
GROUP_SIZES = (
    (1, 2, 4, 8, 9, 16, 32),
    (1, 8, 32, 99, 512, 2048, 8192, 32768),
    (1, 8, 32, 128, 512, 2048, 9999),
)
METHODS = {"parallel": "Фиксированный пул", "forkjoin": "ForkJoin"}
COLORS = {"parallel": "#24705e", "forkjoin": "#4e56a8"}
QUERY_RESULT = re.compile(r"Q(\d+) \S+ \S+ \d+ count=\d+ ms=(\d+)")


def cpu_count():
    try:
        return int(subprocess.check_output(["nproc"], text=True))
    except FileNotFoundError:
        return len(os.sched_getaffinity(0))


def worker_counts(p):
    counts = []
    workers = 1
    while workers < p:
        counts.append(workers)
        workers *= 2
    return counts + [p, 2 * p]


def worker_cpu_time(pid, method):
    prefix = "ForkJoinPool-" if method == "forkjoin" else "pool-"
    times = {}
    for thread in Path(f"/proc/{pid}/task").iterdir():
        try:
            if (thread / "comm").read_text().startswith(prefix):
                times[int(thread.name)] = int((thread / "schedstat").read_text().split()[0])
        except (FileNotFoundError, ProcessLookupError):
            continue  # A JVM thread can exit while its files are being read.
    return times


def read_query_time(stdout, number):
    for line in stdout:
        result = QUERY_RESULT.fullmatch(line.strip())
        if result:
            if int(result[1]) != number:
                raise RuntimeError(f"Expected result {number}, received {line.strip()}")
            return int(result[2])
    raise RuntimeError(f"Java stopped before returning result {number}")


def measure(method, workers, thresholds, queries, query_lines, *, profile=False):
    command = ["java", "-cp", "out", "lab3.Main", "--queries", "/dev/stdin",
               "--method", method, "--workers", str(workers)]
    if method == "forkjoin":
        for step, threshold in enumerate(thresholds, start=1):
            command.extend((f"--s{step}", str(threshold)))
    print(f"{method}, workers={workers}, thresholds={thresholds}, queries={queries}", flush=True)

    samples = {query: [] for query in queries}
    worker_samples = []
    with subprocess.Popen(command, cwd=ROOT, stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True) as process:
        try:
            if not any(line.startswith("Index was built") for line in process.stdout):
                raise RuntimeError("Java did not finish building the index")
            number = 0
            for repeat in range(WARMUPS + REPEATS):
                for query in queries:
                    number += 1
                    measuring = repeat >= WARMUPS
                    if profile and measuring:
                        before = worker_cpu_time(process.pid, method)
                    print(query_lines[query - 1], file=process.stdin, flush=True)
                    elapsed = read_query_time(process.stdout, number)
                    if measuring:
                        samples[query].append(elapsed)
                    if profile and measuring:
                        after = worker_cpu_time(process.pid, method)
                        if not after:
                            raise RuntimeError(f"No worker threads found for {method}")
                        worker_samples.append({tid: ns - before.get(tid, 0) for tid, ns in after.items()})
        except BaseException:
            process.kill()
            raise
        finally:
            process.stdin.close()
        process.stdout.read()
        if process.wait():
            raise RuntimeError(f"Java exited with status {process.returncode}")
    return {query: median(times) for query, times in samples.items()}, worker_samples


def save_plot(fig, output, name):
    fig.savefig(output / name, dpi=150, bbox_inches="tight")
    plt.close(fig)


def plot_speedup(output, query, baseline_ms, scaling, workers):
    fig, ax = plt.subplots(figsize=(8, 4.3), layout="constrained")
    ax.plot(workers, workers, "--", color="#83858c", label="Идеальное ускорение")
    for method, label in METHODS.items():
        speedups = [baseline_ms / scaling[method, w][query] for w in workers]
        ax.plot(workers, speedups, "o-", color=COLORS[method], label=label)
    ax.set(title=f"Q{query} · Ускорение поиска", xlabel="Число потоков", ylabel="Ускорение", ylim=(0, None))
    ax.set_xticks(workers)
    ax.grid(alpha=0.23)
    ax.legend()
    save_plot(fig, output, f"speedup-q{query}.png")


def plot_threshold(output, step, sizes, times, thresholds, p):
    fixed = ", ".join(f"s{i + 1}={value}" for i, value in enumerate(thresholds) if i != step)
    selected = thresholds[step] - 1
    fig, ax = plt.subplots(figsize=(8, 4.3), layout="constrained")
    ax.plot(sizes, times, "o-", color=COLORS["forkjoin"])
    ax.axvline(selected, linestyle="--", color="#83858c", label=f"Стандартный размер {selected}")
    ax.set(title=f"Q{HEAVY_QUERY} · Порог шага {step + 1} при {p} потоках ({fixed})",
           xlabel="Максимальный размер группы, рейсов", ylabel="Медиана времени, мс", xscale="log")
    if max(times) >= 10 * min(times):
        ax.set_yscale("log")
    ax.set_xticks(sizes, [str(size) for size in sizes])
    ax.grid(alpha=0.23)
    ax.legend()
    save_plot(fig, output, f"threshold-s{step + 1}.png")


def plot_work(output, profiles, fastest, p):
    fig, axes = plt.subplots(1, 2, figsize=(10, 4.4), sharey=True, layout="constrained")
    fig.suptitle(f"Q{HEAVY_QUERY} · Процессорное время потоков, P = {p}")
    for ax, title, method in zip(axes, ("Простая версия", "Самая быстрая версия"), ("parallel", fastest)):
        samples = profiles[method]
        tids = sorted({tid for sample in samples for tid in sample})
        times = [median(sample.get(tid, 0) for sample in samples) / 1_000_000 for tid in tids]
        times.extend([0] * (p - len(times)))
        positions = list(range(1, len(times) + 1))
        ax.bar(positions, times, color=COLORS[method])
        ax.set(title=f"{title}\n{METHODS[method]}", xlabel="Поток")
        ax.set_xticks(positions[::max(1, len(times) // 12)])
        ax.grid(axis="y", alpha=0.23)
    axes[0].set_ylabel("Медиана процессорного времени, мс")
    save_plot(fig, output, f"workers-q{HEAVY_QUERY}.png")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for step, threshold in enumerate(DEFAULT_THRESHOLDS, start=1):
        parser.add_argument(f"--s{step}", type=int, default=threshold, help=f"ForkJoin threshold (default: {threshold})")
    args = parser.parse_args()
    thresholds = (args.s1, args.s2, args.s3)
    if min(thresholds) < 2:
        parser.error("ForkJoin thresholds must be at least 2")
    if not Path("/proc/self/task").is_dir():
        parser.error("thread CPU profiling requires Linux /proc")
    if not (ROOT / "data/schedule.bin").exists():
        parser.error("generate data/schedule.bin with ./gen.sh first")

    subprocess.run(["./build.sh"], cwd=ROOT, check=True)
    query_lines = (ROOT / "data/queries.txt").read_text().splitlines()
    output = ROOT / "plots"
    output.mkdir(exist_ok=True)
    p = cpu_count()
    workers = worker_counts(p)
    baseline, _ = measure("baseline", 1, thresholds, QUERIES, query_lines)
    scaling = {(method, w): measure(method, w, thresholds, QUERIES, query_lines)[0]
               for w in workers for method in METHODS}
    for query in QUERIES:
        plot_speedup(output, query, baseline[query], scaling, workers)

    heavy_only = (HEAVY_QUERY,)
    threshold_times = {}
    for step, sizes in enumerate(GROUP_SIZES):
        sizes = sorted({*sizes, thresholds[step] - 1})
        times = []
        for size in sizes:
            config = thresholds[:step] + (size + 1,) + thresholds[step + 1:]
            if config not in threshold_times:
                measured, _ = measure("forkjoin", p, config, heavy_only, query_lines)
                threshold_times[config] = measured[HEAVY_QUERY]
            times.append(threshold_times[config])
        plot_threshold(output, step, sizes, times, thresholds, p)

    fastest = min(METHODS, key=lambda method: scaling[method, p][HEAVY_QUERY])
    profiles = {method: measure(method, p, thresholds, heavy_only, query_lines, profile=True)[1]
                for method in dict.fromkeys(("parallel", fastest))}
    plot_work(output, profiles, fastest, p)


if __name__ == "__main__":
    main()
