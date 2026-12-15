package lab3;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.stream.Collectors;

import lab3.Answer.RouteResult;
import lab3.Search.Route;

/** Your stage 2 solution. Run: ./run.sh --impl lab3.StudentAggregator --rate 100 */
public class StudentAggregator implements Aggregator {
    private static final long TIMEOUT_THRESHOLD_MS = 2; 
    private static final long TIMEOUT_THRESHOLD_NS = Duration.ofMillis(TIMEOUT_THRESHOLD_MS).toNanos();

    private final Kit kit;
    private final ExecutorService ioExecutor;
    private final ExecutorService processExecutor;

    public StudentAggregator(Kit kit) { 
        this.kit = kit;

        var poolSizeStr = kit.options().getOrDefault("pool", "100");
        int poolSize = -1, ioPoolSize, processPoolSize;
        try {
            poolSize = Integer.parseInt(poolSizeStr);
            if (poolSize < 2) throw new NumberFormatException();
        } catch (NumberFormatException nfe) { 
            System.err.println("Option 'pool' must be integer value greater than 1");
            System.exit(1);
        };
        if (poolSize % 2 == 0) {
            ioPoolSize = poolSize / 2;
            processPoolSize = poolSize / 2;
        } else {
            ioPoolSize = poolSize / 2;
            processPoolSize = poolSize / 2 + 1;
        }

        Function<Integer, ExecutorService> selectExecutor = (exPoolSize) -> { 
            switch (kit.options().getOrDefault("threads_type", "virtual")) {
                case "virtual":
                    return Executors.newVirtualThreadPerTaskExecutor();
                case "platform":
                    return Executors.newFixedThreadPool(exPoolSize);
                default:
                    throw new RuntimeException("Option 'threads_type' must be \"virtual\" or \"platform\"");
            }
        };
        ioExecutor = selectExecutor.apply(ioPoolSize);
        processExecutor = selectExecutor.apply(processPoolSize);
    }

    @Override public CompletableFuture<Answer> search(Search s) {
        return CompletableFuture.supplyAsync(() -> searchImpl(s), processExecutor);
    }

    private Answer searchImpl(Search s) {
        var cachedResults = new ConcurrentHashMap<PriceKey, Future<PriceResult>>();
        s.routes()
            .forEach(r -> r.flights().forEach(f -> {
                cachedResults.computeIfAbsent(f.priceKey(), priceKey -> ioExecutor.submit(() -> {
                    PriceResult priceResult;
                    do {
                        priceResult = kit.client().get(priceKey, 
                            s.id(), 
                            s.remaining().minusMillis(TIMEOUT_THRESHOLD_MS));
                    } while (priceResult.kind() == PriceResult.Kind.ERR);
                    return priceResult; 
                }));
            }));

        var routeResults = s.routes()
            .stream()
            .map(r -> processExecutor.submit(() -> findPrices(r, s, cachedResults)))
            .map(t -> {
                try {
                    return t.get();
                } catch (InterruptedException | ExecutionException e) {
                    e.printStackTrace();
                    System.exit(1); // TODO: штатно ли такое поведение?
                    return RouteResult.UNPRICED; // unreachable
                }
            })
            .toList();

        return Answer.of(s, routeResults);
    }

    private RouteResult findPrices(Route route, Search s, Map<PriceKey, Future<PriceResult>> cachedResults) {
        var flightPrices = route.flights()
            .stream()
            .map(f -> cachedResults.get(f.priceKey()))
            .map(fut -> {
                try {
                    return fut.get(s.remainingNanos() - TIMEOUT_THRESHOLD_NS, TimeUnit.NANOSECONDS);
                } catch (InterruptedException | ExecutionException e) {
                    e.printStackTrace();
                    System.exit(1); // TODO: штатно ли такое поведение?
                    return PriceResult.TIMEOUT; // unreachable
                } catch (TimeoutException te) {
                    fut.cancel(true);
                    return PriceResult.TIMEOUT;
                } catch (CancellationException ce) {
                    return PriceResult.TIMEOUT; // Возможно, произошла отмена в другом потоке (то, что тремя строками выше)
                }
            })
            .collect(Collectors.toCollection(ArrayList::new));

        int sumPrice = 0;
        boolean allPriced = true;
        for (int i = 0; i < flightPrices.size(); ++i) {
            var flightPrice = flightPrices.get(i);
            if (!flightPrice.ok()) {
                allPriced = false;
                continue;
            }
            var price = flightPrice.priceOf(route.flights().get(i).id());
            if (price == -1) {
                return RouteResult.NO_SEATS;
            }
            sumPrice += price;
        }

        return allPriced ? RouteResult.priced(sumPrice) : RouteResult.UNPRICED;
    }
}
