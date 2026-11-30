package lab3.top10;

import java.time.Instant;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;

import lab3.Main.FromTo;
import lab3.Main.Flight;

import static lab3.Main.schedule;
import static lab3.Main.fromToFlights;
import static lab3.Main.airportToFlights;
import static lab3.Main.flightsCmp;
import static lab3.top10.Top10.lowerBound;

public final class Baseline implements Top10 {
    private static class Context {
        List<Flight> flights;
        int from;
        int to;
        int day;
        SortedSet<Route> boundedTop10;
        AtomicInteger flightCounter;
        BitSet visited;
        Route worst;

        public Context(int from, int to, int day) {
            this.flights = new ArrayList<>(3);
            this.from = from; 
            this.to = to;
            this.day = day;
            this.boundedTop10 = new TreeSet<>(); 
            this.flightCounter = new AtomicInteger(0);
            this.visited = new BitSet(schedule.nAirports);
            this.worst = null;
        }
    }

    private void top10Inner(Context ctx, int sum) {
        if (!ctx.flights.isEmpty() && ctx.flights.getLast().toId() == ctx.to) {
            if (ctx.boundedTop10.size() < 10 || (ctx.worst != null && ctx.worst.compareTo(ctx.flights, sum) > 0)) {
                var route = Route.from(ctx.flights, sum);
                ctx.boundedTop10.add(route);
                if (ctx.boundedTop10.size() > 10) {
                    ctx.boundedTop10.removeLast();
                }
                ctx.worst = ctx.boundedTop10.last();
            }
            ctx.flightCounter.incrementAndGet();
            return;
        }

        var airportId = ctx.flights.isEmpty() ? ctx.from : ctx.flights.getLast().toId();
        if (ctx.visited.get(airportId)) {
            return;
        }

        if (ctx.flights.size() >= 3) {
            return;
        }

        int depLeftBound, depRightBound;
        if (ctx.flights.isEmpty()) {
            depLeftBound = ctx.day * 1440;
            depRightBound = (ctx.day + 1) * 1440;
        } else {
            depLeftBound = ctx.flights.getLast().arr() + 60;
            depRightBound = ctx.flights.getLast().arr() + 361;
        }
        var startDummy = new Flight(Integer.MIN_VALUE, 0, 0, 0, depLeftBound, 0, 0);
        var endDummy = new Flight(Integer.MIN_VALUE, 0, 0, 0, depRightBound, 0, 0);

        List<Flight> fromFlights;
        if (ctx.flights.size() == 2) {
            var fromTo = new FromTo(airportId, ctx.to);
            fromFlights = fromToFlights.get(fromTo);
        } else {
            fromFlights = airportToFlights.get(airportId);
        }
        if (fromFlights == null || fromFlights.isEmpty()) {
            return;
        }
        
        var l = lowerBound(fromFlights, startDummy, flightsCmp);
        var r = lowerBound(fromFlights, endDummy, flightsCmp);
        if (ctx.flights.size() == 2) {
            ctx.flightCounter.addAndGet(r - l);
            for (int i = l; i < r; ++i) {
                var flight3 = fromFlights.get(i);
                if (ctx.worst == null || sum + flight3.price() <= ctx.worst.sum()) {
                    var route = Route.from(ctx.flights, flight3, sum);
                    ctx.boundedTop10.add(route);
                    if (ctx.boundedTop10.size() > 10) {
                        ctx.boundedTop10.removeLast();
                    }
                    ctx.worst = ctx.boundedTop10.last();
                }
            }
        } else {
            for (int i = l; i < r; ++i) {
                var flight = fromFlights.get(i);
                ctx.flights.addLast(flight);
                ctx.visited.set(airportId);
                top10Inner(ctx, sum + flight.price());
                ctx.flights.removeLast();
                ctx.visited.clear(airportId);
            }
        }
    } 

    @Override
    public Top10Result top10(int from, int to, int day) {
        var ctx = new Context(from, to, day);
        var start = Instant.now();
        top10Inner(ctx, 0);
        var end = Instant.now();
        var top10 = ctx.boundedTop10.stream().map(Route::getFlights).toList();
        return new Top10Result(top10, from, to, day, ctx.flightCounter.get(), end.toEpochMilli() - start.toEpochMilli());
    }

    @Override
    public void close() throws Exception { }
}


