set encoding utf8
set terminal pngcairo size 1100,620 font "DejaVu Sans,14"
set border 3 lc rgb "#526175"
set tics nomirror
set grid ytics lc rgb "#dbe3eb"
set lmargin 10
set rmargin 5
set yrange [0:*]
set output "scaling.png"
set title "Время выполнения • среднее по трём запускам" offset 0,0.5
set ylabel "Время, с"
set xlabel "Число партиций и Map-воркеров"
set xtics ("1" 1, "2" 2, "4" 4, "8" 8)
set xrange [0.7:8.3]
set key top right
plot "< awk '$1==1' measurements.tsv" using 2:($4/1000) smooth unique with linespoints lw 3 pt 7 ps 1.5 lc rgb "#275ba5" title "Уровень 1", \
     "< awk '$1==2' measurements.tsv" using 2:($4/1000) smooth unique with linespoints lw 3 pt 5 ps 1.5 lc rgb "#008373" title "Уровень 2"

set output "shuffle.png"
set title "Число записей в shuffle при P = 4"
unset key
unset xlabel
set ylabel "Записи"
set xrange [-0.6:2.6]
set yrange [0:*]
set offsets 0,0,graph 0.12,0
set xtics ("Уровень 1" 0, "Уровень 2" 1, "Уровень 4" 2)
set boxwidth 0.55
set style fill solid
pos(l) = (l==4 ? 2 : l-1)
plot "measurements.tsv" skip 1 using ($2==4 && $3==1?pos($1):1/0):5:($1==1?0x275ba5:$1==2?0x008373:0xc96229) with boxes lc rgb variable, \
     "" skip 1 using ($2==4 && $3==1?pos($1):1/0):5:(sprintf("%d",$5)) with labels offset 0,1
