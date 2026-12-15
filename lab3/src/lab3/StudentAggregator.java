package lab3;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

import lab3.Answer.RouteResult;
import lab3.Search.Route;

/** Your stage 2 solution. Run: ./run.sh --impl lab3.StudentAggregator --rate 100 */
public class StudentAggregator implements Aggregator {
    private static final long TIMEOUT_THRESHOLD_MS = 2; 
    private static final long TIMEOUT_THRESHOLD_NS = Duration.ofMillis(TIMEOUT_THRESHOLD_MS).toNanos();

    private final Kit kit;
    private final ExecutorService executor;
    private final HashMap<String, Semaphore> airlineSemaphores;

    public StudentAggregator(Kit kit) { 
        this.kit = kit;
        this.airlineSemaphores = kit.limits()
            .entrySet()
            .stream()
            .collect(Collectors.toMap(
                kv -> kv.getKey(),
                kv -> new Semaphore(kv.getValue()),
                (a1, a2) -> a2,
                HashMap::new
            ));

        var poolSizeStr = kit.options().getOrDefault("pool", "100");
        int poolSize = 1;
        try {
            poolSize = Integer.parseInt(poolSizeStr);
            if (poolSize < 2) throw new NumberFormatException();
        } catch (NumberFormatException nfe) { 
            System.err.println("Option 'pool' must be integer value greater than 1");
            System.exit(1);
        };

        this.executor = switch (kit.options().getOrDefault("threads_type", "virtual")) {
            case "virtual":
                yield Executors.newVirtualThreadPerTaskExecutor();
            case "platform":
                yield Executors.newFixedThreadPool(poolSize);
            default:
                throw new RuntimeException("Option 'threads_type' must be \"virtual\" or \"platform\"");
        };
    }

    @Override public CompletableFuture<Answer> search(Search s) {
        return CompletableFuture.supplyAsync(() -> searchImpl(s), executor);
    }

    private Answer searchImpl(Search s) {
        var cachedResults = new HashMap<PriceKey, Future<PriceResult>>();
        s.routes()
            .forEach(r -> r.flights().forEach(f -> {
                cachedResults.computeIfAbsent(f.priceKey(), priceKey -> executor.submit(() -> {
                    var airlineSemaphore = airlineSemaphores.get(f.airline());
                    PriceResult priceResult;
                    do {
                        if (!airlineSemaphore.tryAcquire(s.remainingNanos() - TIMEOUT_THRESHOLD_NS, TimeUnit.NANOSECONDS)) {
                            return PriceResult.TIMEOUT;
                        }
                        try {
                            priceResult = kit.client().get(priceKey, 
                                s.id(), 
                                s.remaining().minusMillis(TIMEOUT_THRESHOLD_MS));
                        } finally {
                            airlineSemaphore.release();
                        }
                    } while (priceResult.kind() == PriceResult.Kind.ERR);
                    return priceResult; 
                }));
            }));

        var routeResults = s.routes()
            .stream()
            .map(r -> findPrices(r, s, cachedResults))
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
