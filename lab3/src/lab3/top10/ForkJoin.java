package lab3.top10;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.atomic.AtomicInteger;

import lab3.Main.Flight;
import lab3.Main.FromTo;

import static lab3.Main.fromToFlights;
import static lab3.Main.airportToFlights;
import static lab3.Main.flightsCmp;
import static lab3.top10.Top10.lowerBound;

public final class ForkJoin implements Top10 {
    private ForkJoinPool forkJoinPool;
    private int workers;
    private int step1GroupSize;
    private int step2GroupSize;
    private int step3GroupSize;

    private static class Context {
        int from;
        int to;
        int day;
        BoundedTop10Set boundedTop10;
        AtomicInteger flightCounter = new AtomicInteger(0);

        public Context(int from, int to, int day, int workers) {
            this.from = from; 
            this.to = to;
            this.day = day;
            this.boundedTop10 = new BoundedTop10Set(workers);
        }
    }

    private static class BoundedTop10Set {
        private List<SortedSet<Route>> tops = Collections.synchronizedList(new ArrayList<>());
        private ThreadLocal<SortedSet<Route>> localTop10;
        private ThreadLocal<Route> localWorst = new ThreadLocal<>();
        
        public BoundedTop10Set(int workers) {
            this.tops = Collections.synchronizedList(new ArrayList<>(workers));
            this.localTop10 = ThreadLocal.withInitial(() -> {
                var top10 = new TreeSet<Route>();
                tops.add(top10);
                return top10;
            });
        }

        public void add(List<Flight> flights, int sum) {
            var top10 = localTop10.get();
            var worst = localWorst.get();
            if (top10.size() < 10 || (worst != null && worst.compareTo(flights, sum) > 0)) {
                top10.add(Route.from(flights, sum));
                if (top10.size() > 10) {
                    top10.removeLast();
                }
                localWorst.set(top10.getLast());
            }
        }

        public Route getWorst() {
            return localWorst.get();
        }

        public List<Flight[]> top10Snapshot() {
            var routes = new TreeSet<Route>();
            this.tops.forEach(top10 -> routes.addAll(top10));
            return routes.stream()
                .map(Route::getFlights)
                .limit(10)
                .toList();
        }
    }

    public ForkJoin(int workers, int step1GroupSize, int step2GroupSize, int step3GroupSize) {
        this.forkJoinPool = new ForkJoinPool(workers);
        this.workers = workers;
        this.step1GroupSize = step1GroupSize;
        this.step2GroupSize = step2GroupSize;
        this.step3GroupSize = step3GroupSize;
    }

    private void forkingStep3(Context ctx, Flight flight1, Flight flight2, List<Flight> fromFlights, int l, int r) {
        if (r - l < this.step3GroupSize) {
            var worst = ctx.boundedTop10.getWorst(); 
            for (int i = l; i < r; ++i) {
                var flight3 = fromFlights.get(i);
                var sum = flight1.price() + flight2.price() + flight3.price();
                if (worst == null || sum <= worst.sum()) {
                    ctx.boundedTop10.add(List.of(flight1, flight2, flight3), sum);
                }
            }
        } else {
            var mid = (l + r) / 2;
            var leftTask = ForkJoinTask.adapt(() -> forkingStep3(ctx, flight1, flight2, fromFlights, l, mid));
            var rightTask = ForkJoinTask.adapt(() -> forkingStep3(ctx, flight1, flight2, fromFlights, mid, r));
            leftTask.fork();
            rightTask.invoke();
            leftTask.join();
        }
    }

    private void step3(Context ctx, Flight flight1, Flight flight2) {
        var airportId = flight2.toId();

        var depLeftBound = flight2.arr() + 60;
        var depRightBound = flight2.arr() + 361;
        var startDummy = new Flight(Integer.MIN_VALUE, 0, 0, 0, depLeftBound, 0, 0);
        var endDummy = new Flight(Integer.MIN_VALUE, 0, 0, 0, depRightBound, 0, 0);
        
        var fromTo = new FromTo(airportId, ctx.to);
        var fromFlights = fromToFlights.get(fromTo);
        if (fromFlights == null || fromFlights.isEmpty()) {
            return;
        }

        var l = lowerBound(fromFlights, startDummy, flightsCmp);
        var r = lowerBound(fromFlights, endDummy, flightsCmp);
        ctx.flightCounter.addAndGet(r - l);
        forkingStep3(ctx, flight1, flight2, fromFlights, l, r);
    }

    private void forkingStep2(Context ctx, Flight flight1, List<Flight> fromFlights, int l, int r) {
        if (r - l < this.step2GroupSize) {
            for (int i = l; i < r; ++i) {
                var flight2 = fromFlights.get(i);
                if (flight1.fromId() == flight2.toId()) {
                    continue;
                }
                if (flight2.toId() == ctx.to) {
                    ctx.boundedTop10.add(List.of(flight1, flight2), flight1.price() + flight2.price());
                    ctx.flightCounter.incrementAndGet();
                    continue;
                }
                step3(ctx, flight1, flight2);
            }
        } else {
            var mid = (l + r) / 2;
            var leftTask = ForkJoinTask.adapt(() -> forkingStep2(ctx, flight1, fromFlights, l, mid));
            var rightTask = ForkJoinTask.adapt(() -> forkingStep2(ctx, flight1, fromFlights, mid, r));
            leftTask.fork();
            rightTask.invoke();
            leftTask.join();
        }
    }

    private void step2(Context ctx, Flight flight1) {
        var airportId = flight1.toId();

        var depLeftBound = flight1.arr() + 60;
        var depRightBound = flight1.arr() + 361;
        var startDummy = new Flight(Integer.MIN_VALUE, 0, 0, 0, depLeftBound, 0, 0);
        var endDummy = new Flight(Integer.MIN_VALUE, 0, 0, 0, depRightBound, 0, 0);

        var fromFlights = airportToFlights.get(airportId);
        if (fromFlights == null || fromFlights.isEmpty()) {
            return;
        }

        var l = lowerBound(fromFlights, startDummy, flightsCmp);
        var r = lowerBound(fromFlights, endDummy, flightsCmp);
        forkingStep2(ctx, flight1, fromFlights, l, r);
    }

    private void forkingStep1(Context ctx, List<Flight> fromFlights, int l, int r) {
        if (r - l < this.step1GroupSize) {
            for (int i = l; i < r; ++i) {
                var flight1 = fromFlights.get(i);
                if (flight1.toId() == ctx.to) {
                    ctx.boundedTop10.add(List.of(flight1), flight1.price());
                    ctx.flightCounter.incrementAndGet();
                    continue;
                }
                step2(ctx, flight1);
            }
        } else {
            var mid = (l + r) / 2;
            var leftTask = ForkJoinTask.adapt(() -> forkingStep1(ctx, fromFlights, l, mid));
            var rightTask = ForkJoinTask.adapt(() -> forkingStep1(ctx, fromFlights, mid, r));
            leftTask.fork();
            rightTask.invoke();
            leftTask.join();
        }
    }

    private void step1(Context ctx) {
        var airportId = ctx.from;

        var depLeftBound = ctx.day * 1440;
        var depRightBound = (ctx.day + 1) * 1440;
        var startDummy = new Flight(Integer.MIN_VALUE, 0, 0, 0, depLeftBound, 0, 0);
        var endDummy = new Flight(Integer.MIN_VALUE, 0, 0, 0, depRightBound, 0, 0);

        var fromFlights = airportToFlights.get(airportId);
        if (fromFlights == null || fromFlights.isEmpty()) {
            return;
        }

        var l = lowerBound(fromFlights, startDummy, flightsCmp);
        var r = lowerBound(fromFlights, endDummy, flightsCmp);
        forkingStep1(ctx, fromFlights, l, r);
    }

    @Override
    public Top10Result top10(int from, int to, int day) {
        var ctx = new Context(from, to, day, this.workers);
        var start = Instant.now();
        this.forkJoinPool.invoke(ForkJoinTask.adapt(() -> step1(ctx)));
        var end = Instant.now();
        var top10 = ctx.boundedTop10.top10Snapshot();
        return new Top10Result(top10, from, to, day, ctx.flightCounter.get(), end.toEpochMilli() - start.toEpochMilli());
    }

    @Override
    public void close() throws Exception {
        this.forkJoinPool.close();
    }
}
