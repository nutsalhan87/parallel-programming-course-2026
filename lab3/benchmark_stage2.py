#!/usr/bin/env python3
"""Парные замеры этапа 2 и сравнение пулов. Требуются JDK 21+ и Matplotlib."""

import argparse
import csv
import subprocess
from contextlib import contextmanager
from itertools import count
from pathlib import Path

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt


ROOT = Path(__file__).resolve().parent
PLOTS = ROOT / "plots"
RATES = (25, 100, 400)
FIELDS = "rate n p50ms p99ms maxms late% partial% answered% wrong orphans LIMIT req/srch threads rssMB status".split()
COLORS = ("#24705e", "#4e56a8", "#cb602e")


@contextmanager
def mock_server(port):
    if port is not None:
        yield port
        return

    port = 17700
    with subprocess.Popen(["./run-mock.sh", "--port", str(port)], cwd=ROOT,
                          stdout=subprocess.PIPE, text=True) as mock:
        try:
            for line in mock.stdout:
                print(line, end="", flush=True)
                if f"listening on 127.0.0.1:{port}" in line:
                    break
            else:
                raise RuntimeError("Не удалось запустить мок. Для работающего мока укажите --port.")
            yield port
        finally:
            mock.terminate()


def measure(args, port, rate, mode, pool):
    cmd = ["./run.sh", "--rate", str(rate), "--port", str(port),
           "--seconds", str(args.seconds), "--warmup", str(args.warmup),
           "--opt", f"threads_type={mode}"]
    if pool is not None:
        cmd.extend(["--opt", f"pool={pool}"])
    print(f"rate={rate:4}  {mode:8}  pool={pool or '-'} ... ", end="", flush=True)
    # Отдельная JVM на точку, чтобы старые пулы не влияли на следующие замеры.
    result = subprocess.run(cmd, cwd=ROOT, stdout=subprocess.PIPE, text=True,
                            timeout=args.seconds + args.warmup + 60)
    for line in result.stdout.splitlines():
        values = line.split()
        if (result.returncode == 0 and len(values) == len(FIELDS)
                and values[0] == str(rate) and values[-1] in ("HOLDS", "fails")):
            row = dict(zip(FIELDS, values))
            print(f"{row['status']}  p99={row['p99ms']} мс  answered={row['answered%']}%  "
                  f"late={row['late%']}%  wrong={row['wrong']}  orphans={row['orphans']}  "
                  f"LIMIT={row['LIMIT']}", flush=True)
            return dict(mode=mode, pool=pool, **row)
    raise RuntimeError(f"Стенд не вернул результат (код {result.returncode}):\n{result.stdout}")


def plot(name, title, xlabel, ylabel, series, threshold, percent=False, failures=()):
    path = PLOTS / f"s2-{name}.png"
    fig, ax = plt.subplots(figsize=(8, 4.3), layout="constrained")
    ax.axhline(threshold, linestyle="--", color="#83858c", label=f"Порог {threshold}")
    for i, (label, points) in enumerate(series):
        xs, ys = zip(*points)
        ax.plot(xs, ys, "o-", color=COLORS[i], label=label)
    if failures:
        ax.scatter(*zip(*failures), marker="x", s=95, linewidths=2, color="#ae322a",
                   zorder=3, label="Первый fails")
    ax.set(title=title, xlabel=xlabel, ylabel=ylabel)
    if percent:
        ax.set_ylim(top=101)
    ax.grid(alpha=0.23)
    ax.legend(loc="upper center", bbox_to_anchor=(0.5, -0.16), ncol=2)
    fig.savefig(path, dpi=150, bbox_inches="tight")
    plt.close(fig)
    print(f"Готово: plots/{path.name}", flush=True)


def benchmark(args, port):
    cache = {}
    with (PLOTS / "s2-results.csv").open("w", newline="", encoding="utf-8") as file:
        writer = csv.DictWriter(file, fieldnames=["mode", "pool", *FIELDS])
        writer.writeheader()

        def sample(rate, mode, pool=None):
            key = (rate, mode, pool)
            if key not in cache:
                cache[key] = measure(args, port, rate, mode, pool)
                writer.writerow(cache[key])
                file.flush()
            return cache[key]

        print("1/2. Парные замеры с шагом 25 поисков/с", flush=True)
        pairs = []
        for rate in count(25, 25):
            platform = sample(rate, "platform", args.pool)
            virtual = sample(rate, "virtual")
            pairs.append((platform, virtual))
            if platform["status"] == virtual["status"] == "fails":
                break

        def paired_plot(name, title, metric, ylabel, threshold):
            labels = (f"Платформенные (pool={args.pool})", "Виртуальные")
            series, failures = [], []
            for label, rows in zip(labels, zip(*pairs)):
                series.append((label, [(int(row["rate"]), float(row[metric])) for row in rows]))
                first = next(row for row in rows if row["status"] == "fails")
                failures.append((int(first["rate"]), float(first[metric])))
            plot(name, title, "Поисков в секунду", ylabel, series, threshold,
                 percent=metric == "answered%", failures=failures)

        paired_plot("p99", "Время ответа в зависимости от нагрузки", "p99ms", "p99, мс", 300)
        paired_plot("answered", "Доля запросов с ответом OK", "answered%", "answered, %", 98)

        print("2/2. Размер платформенного пула (совпадающие точки используются повторно)", flush=True)
        series = []
        for rate in RATES:
            points = [(pool, float(sample(rate, "platform", pool)["answered%"])) for pool in args.pools]
            series.append((f"rate = {rate}", points))
        plot("pool", "Влияние размера платформенного пула", "Потоков в пуле",
             "answered, %", series, 98, percent=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--pool", type=int, default=100, help="Пул в парных замерах (100)")
    parser.add_argument("--pools", type=int, nargs="+", default=[25, 50, 100, 200, 400, 800],
                        help="Размеры для третьего графика (25 50 100 200 400 800)")
    parser.add_argument("--seconds", type=int, default=20, help="Секунд на замер (20)")
    parser.add_argument("--warmup", type=int, default=5, help="Секунд на прогрев (5)")
    parser.add_argument("--port", type=int, help="Порт уже запущенного мока. По умолчанию скрипт запускает свой на 17700")
    args = parser.parse_args()
    args.pools = sorted(set(args.pools))
    if args.seconds < 1 or args.warmup < 0:
        parser.error("Нужны seconds >= 1 и warmup >= 0")
    if min(args.pool, *args.pools) < 2 or len(args.pools) < 2:
        parser.error("Укажите хотя бы два разных размера в --pools. Все пулы должны быть >= 2")
    if not (ROOT / "data/schedule.bin").is_file():
        parser.error("Сначала создайте data/schedule.bin через ./gen.sh")
    PLOTS.mkdir(exist_ok=True)
    subprocess.run(["./build.sh"], cwd=ROOT, check=True)
    with mock_server(args.port) as port:
        benchmark(args, port)


if __name__ == "__main__":
    try:
        main()
    except (RuntimeError, subprocess.SubprocessError) as error:
        raise SystemExit(str(error))
