package lab3;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import lab3.top10.Baseline;
import lab3.top10.ForkJoin;
import lab3.top10.Parallel;

public class Main {
    public static final int WORKERS = Runtime.getRuntime().availableProcessors();
    public static Schedule schedule;
    public static final Comparator<Flight> flightsCmp = Comparator.comparingInt(Flight::dep).thenComparing(Flight::id);
    public static final Map<Integer, List<Flight>> airportToFlights = new HashMap<>();
    public static final Map<FromTo, List<Flight>> fromToFlights = new HashMap<>();

    public static record FromTo(Integer from, Integer to) {}
    public static record Flight(int id, int airlineId, int fromId, int toId, int dep, int arr, int price) {
        public Flight(int flightId, Schedule schedule) {
            this(flightId, 
                schedule.airline(flightId), 
                schedule.from(flightId), 
                schedule.to(flightId), 
                schedule.dep(flightId), 
                schedule.arr(flightId), 
                schedule.price(flightId));
        }
    }

    private static Optional<List<String>> argParse(String key, int n, String[] args) {
        List<String> parsed = new ArrayList<>(n);

        int keyIdx = -1;
        for (int i = 0; i < args.length; ++i) {
            if (args[i].equals(key)) {
                keyIdx = i;
                break;
            }
        }

        if (keyIdx == -1 || keyIdx + n >= args.length) {
            return Optional.empty();
        }

        for (int i = keyIdx + 1; i <= keyIdx + n; ++i) {
            parsed.add(args[i]);
        }

        return Optional.of(parsed);
    }

    public static void main(String[] args) throws Exception {
        var queries = argParse("--queries", 1, args)
            .map(List::getFirst)
            .orElse("./data/queries.txt");
        var workers = argParse("--workers", 1, args)
            .map(List::getFirst)
            .map(Integer::parseUnsignedInt)
            .orElse(Runtime.getRuntime().availableProcessors());
        var step1GroupSize = argParse("--s1", 1, args)
            .map(List::getFirst)
            .map(Integer::parseUnsignedInt)
            .orElse(10);
        var step2GroupSize = argParse("--s2", 1, args)
            .map(List::getFirst)
            .map(Integer::parseUnsignedInt)
            .orElse(100);
        var step3GroupSize = argParse("--s3", 1, args)
            .map(List::getFirst)
            .map(Integer::parseUnsignedInt)
            .orElse(10000);
        var method = argParse("--method", 1, args)
            .map(List::getFirst)
            .map(m -> {
                switch (m) {
                    case "forkjoin":
                        return new ForkJoin(workers, step1GroupSize, step2GroupSize, step3GroupSize);
                    case "parallel":
                        return new Parallel(workers);
                    case "baseline":
                    default:
                        return new Baseline();
                }
            })
            .orElseGet(Baseline::new);
        System.out.println("Selected method is " + method.getClass().getSimpleName());

        var scheduleBin = argParse("--schedule-bin", 1, args)
            .map(List::getFirst)
            .orElse("./data/schedule.bin");
        try {
            schedule = Schedule.open(Path.of(scheduleBin));
        } catch (IOException e) {
            System.err.println("Error opening schedule file: " + e);
            System.exit(1);
        }

        var start = Instant.now();
        for (int flightId = 0; flightId < schedule.nFlights; ++flightId) {
            var flight = new Flight(flightId, schedule);

            var flights = airportToFlights.computeIfAbsent(flight.fromId, f -> new ArrayList<>());
            flights.add(flight);
            
            var fromTo = new FromTo(flight.fromId, flight.toId);
            var fromToFlightsSet = fromToFlights.computeIfAbsent(fromTo, f-> new ArrayList<>());
            fromToFlightsSet.add(flight);
        }
        airportToFlights.forEach((fromID, flights) -> flights.sort(flightsCmp));
        fromToFlights.forEach((fromTo, flights) -> flights.sort(flightsCmp));
        var end = Instant.now();
        System.out.println("Index was built for " + (end.toEpochMilli() - start.toEpochMilli()) + " ms");
        
        try (BufferedReader reader = Files.newBufferedReader(Path.of(queries))) {
            var cnt = new AtomicInteger(1);
            reader.lines().map(query -> {
                var splitted = query.split("\s");
                var fromId = schedule.airportId(splitted[0]);
                var toId = schedule.airportId(splitted[1]);
                var day = Integer.parseUnsignedInt(splitted[2]);
                return method.top10(fromId, toId, day);
            }).forEachOrdered(result -> {
                var idx = cnt.getAndIncrement();
                System.out.printf("Q%d %s %s %d count=%d ms=%d\n", idx, schedule.airportCode(result.from()), schedule.airportCode(result.to()), result.day(), result.count(), result.ms());
                result.top10().forEach(flights -> {
                    var sum = Arrays.stream(flights).mapToInt(Flight::price).sum();
                    var speed = flights[flights.length - 1].arr() - flights[0].dep();
                    var path = Arrays.stream(flights)
                        .map(Flight::id)
                        .map(v -> v.toString())
                        .collect(Collectors.joining("-"));
                    System.out.printf("  %d %d %s\n", sum, speed, path);
                });
            });
        } catch (IOException e) {
            System.err.println("Error opening queries file: " + e);
            System.exit(2);
        } finally {
            method.close();
        }
    }
}
