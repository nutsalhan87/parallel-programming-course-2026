## Этап 1. Маршруты по расписанию

Скрипт `main.sh [--queries /path/to/queries.txt] [--schedule-bin /path/to/schedule.bin] [--method (baseline | (parallel --workers N) | (forkjoin --workers N --s1 A --s2 B --s3 C))]` выполняет основную программу [`Main.java`](src/lab3/Main.java).

В нем реализованы три алгоритма:

1. Последовательный [`Baseline.java`](src/lab3/top10/Baseline.java)

2. Параллельный [`Parallel.java`](src/lab3/top10/Parallel.java), где распределение по потокам идет только на верхнем уровне, из-за чего задачи могут быть распределены несправедливо

3. Параллельный [`ForkJoin.java`](src/lab3/top10/ForkJoin.java), где задачи даются потокам на каждом уровне

### Результаты 

#### `Baseline`

```
Index was built for 3879 ms
Q1 DYX CDG 1 count=225302318 ms=862
Q2 WQU IST 5 count=281088122 ms=768
Q3 VYR MAD 6 count=324163107 ms=1329
Q4 XMN FRA 1 count=363913616 ms=964
Q5 SJU AMS 3 count=314213333 ms=856
Q6 BEC LHR 0 count=537313269 ms=1364
Q7 LXJ VKO 0 count=284345235 ms=650
Q8 ANC VKO 0 count=268313163 ms=606
Q9 XMN SVO 1 count=322168606 ms=772
Q10 BKY SVO 0 count=302165411 ms=708
Q11 FRE HUK 3 count=972315 ms=145
Q12 TNL LSJ 5 count=669262 ms=95
Q13 WWW CCK 6 count=876102 ms=125
Q14 HBL CCK 3 count=744569 ms=169
Q15 LTA BKY 1 count=534584 ms=93
Q16 IOU WPV 5 count=384838 ms=59
Q17 IWC PXQ 4 count=780469 ms=102
Q18 HSL TRZ 4 count=883396 ms=113
Q19 FHX LEN 4 count=382250 ms=173
Q20 TRZ BEC 1 count=702576 ms=202
```

#### `Parallel.java`

```
Index was built for 5273 ms
Q1 DYX CDG 1 count=225302318 ms=347
Q2 WQU IST 5 count=281088122 ms=226
Q3 VYR MAD 6 count=324163107 ms=168
Q4 XMN FRA 1 count=363913616 ms=235
Q5 SJU AMS 3 count=314213333 ms=185
Q6 BEC LHR 0 count=537313269 ms=294
Q7 LXJ VKO 0 count=284345235 ms=122
Q8 ANC VKO 0 count=268313163 ms=105
Q9 XMN SVO 1 count=322168606 ms=161
Q10 BKY SVO 0 count=302165411 ms=142
Q11 FRE HUK 3 count=972315 ms=20
Q12 TNL LSJ 5 count=669262 ms=31
Q13 WWW CCK 6 count=876102 ms=32
Q14 HBL CCK 3 count=744569 ms=39
Q15 LTA BKY 1 count=534584 ms=37
Q16 IOU WPV 5 count=384838 ms=16
Q17 IWC PXQ 4 count=780469 ms=24
Q18 HSL TRZ 4 count=883396 ms=31
Q19 FHX LEN 4 count=382250 ms=57
Q20 TRZ BEC 1 count=702576 ms=44
```

#### `ForkJoin.java`

```
Index was built for 3999 ms
Q1 DYX CDG 1 count=225302318 ms=239
Q2 WQU IST 5 count=281088122 ms=171
Q3 VYR MAD 6 count=324163107 ms=155
Q4 XMN FRA 1 count=363913616 ms=182
Q5 SJU AMS 3 count=314213333 ms=146
Q6 BEC LHR 0 count=537313269 ms=257
Q7 LXJ VKO 0 count=284345235 ms=115
Q8 ANC VKO 0 count=268313163 ms=114
Q9 XMN SVO 1 count=322168606 ms=139
Q10 BKY SVO 0 count=302165411 ms=150
Q11 FRE HUK 3 count=972315 ms=44
Q12 TNL LSJ 5 count=669262 ms=19
Q13 WWW CCK 6 count=876102 ms=32
Q14 HBL CCK 3 count=744569 ms=28
Q15 LTA BKY 1 count=534584 ms=50
Q16 IOU WPV 5 count=384838 ms=10
Q17 IWC PXQ 4 count=780469 ms=18
Q18 HSL TRZ 4 count=883396 ms=18
Q19 FHX LEN 4 count=382250 ms=26
Q20 TRZ BEC 1 count=702576 ms=33
```

### Графики

#### Ускорение от числа потоков

Для запроса Q1:

![Q1](plots/speedup-q1.png)

Для запроса Q2:

![Q2](plots/speedup-q2.png)

Для запроса Q6:

![Q6](plots/speedup-q6.png)

Для запроса Q11:

![Q11](plots/speedup-q11.png)

Как видно из графиков, в основном до 4 потоков ускорение еще близко к идеальному, но далее оно становится меньше. 

К тому же на запросах Q1, Q2 и Q6 параллельная версия, где разбиение идет тоько в самом начале, быстрее, чем с использованием ForkJoin. 
Я объясняю это тем, что на больштх запросах можно предполагать, что разбиение примерно равномерное из-за количества данных, а потому разбив один раз можно просто выполнять свою работу до конца.
В случае же ForkJoin приходится постоянно выполнять дополнительную работу по созданию задач и постановку их в очередь.

Также не имеет смысла делать количество потоков больше, чем количество ядер системы.

#### Время от размера задачи 

Размер задачи на верхнем уровне:

![s1](plots/threshold-s1.png)

Размер задачи на среднем уровне:

![s2](plots/threshold-s2.png)

Размер задачи на нижнем уровне:

![s3](plots/threshold-s3.png)

Выявить паттерн работы в зависимости от размера задачи на верхнем и среднем уровне я не могу. Но вот на нижнем уровне вырисовывается явное повышение производительности до размера задачи в 2048 элементов, после чего производительность снова начинает ухудшаться. 

#### Работа каждого потока

![w](plots/workers-q1.png)

В целом видно, что для ForkJoin распределение задач между потоками более справедливое.

## Этап 2. Определение цены с помощью (не)реальных сервисов авиакомпаний

### Графики

#### Время ответа в зависмости от нагрузки

![p99](plots/s2-p99.png)

#### Доля запросов с ответом ОК

![answered](plots/s2-answered.png)

#### Влияние размера пула потоков на долю запросов с ответом ОК

![pool](plots/s2-pool.png)