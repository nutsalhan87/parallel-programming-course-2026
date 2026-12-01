package lab3.top10;

import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import lab3.Main.Flight;

public sealed interface Top10 extends AutoCloseable permits Baseline, ForkJoin, Parallel {
    Top10Result top10(int from, int to, int day);

    public static record Top10Result(List<Flight[]> top10, int from, int to, int day, long count, long ms) {}

    static <T> int lowerBound(List<T> collection, T bound, Comparator<T> cmp) {
        var res = Collections.binarySearch(collection, bound, cmp);
        if (res < 0) {
            res = -res - 1;
        } else {
            while (res > 0 && collection.get(res - 1) == bound) {
                res--;
            }
        }
        return res;
    }

    static record Route(Flight flight1, Flight flight2, Flight flight3, int sum, int speed, long id12, int id3) implements Comparable<Route> {
        public static Route from(List<Flight> flights, int sum) {
            if (flights.isEmpty() || flights.size() > 3) {
                throw new IllegalArgumentException("Route can't be empty or have more than 3 flights.");
            }
            var speed = flights.getLast().arr() - flights.getFirst().dep();
            Flight flight1 = null, flight2 = null, flight3 = null;
            long id1 = 0, id2 = 0; int id3 = 0;
            try {
                flight1 = flights.get(0); id1 = flight1.id();
                flight2 = flights.get(1); id2 = flight2.id();
                flight3 = flights.get(2); id3 = flight3.id();
            } catch (IndexOutOfBoundsException e) { }
            long id12 = (id1 << 32) | id2;
            return new Route(flight1, flight2, flight3, sum, speed, id12, id3);
        }

        public static Route from(List<Flight> flights, Flight flight3, int sum) {
            var flight1 = flights.get(0);
            var flight2 = flights.get(1);
            var speed = flight3.arr() - flight1.dep();
            long id1 = flight1.id(), id2 = flight2.id();
            return new Route(flight1, flight2, flight3, sum + flight3.price(), speed, (id1 << 32) | id2, flight3.id());
        }

        public Flight[] getFlights() {
            if (flight2 == null) {
                return new Flight[] {flight1};
            } else if (flight3 == null) {
                return new Flight[] {flight1, flight2};
            } else {
                return new Flight[] {flight1, flight2, flight3};
            }
        }

        @Override
        public int compareTo(Route another) {
            if (this.sum != another.sum) {
                return this.sum - another.sum;
            }
            if (this.speed != another.speed) {
                return this.speed - another.speed;
            }
            if (this.id12 != another.id12) {
                return Long.compare(this.id12, another.id12);
            }
            return this.id3 - another.id3;
        }

        public int compareTo(List<Flight> flights, int sum) {
            if (this.sum != sum) {
                return this.sum - sum;
            }

            var speed = flights.getLast().arr() - flights.getFirst().dep();
            if (this.speed != speed) {
                return this.speed - speed;
            }

            long id1 = 0, id2 = 0; int id3 = 0;
            try {
                id1 = flights.get(0).id();
                id2 = flights.get(1).id();
                id3 = flights.get(2).id();
            } catch (IndexOutOfBoundsException e) { }
            long id12 = (id1 << 32) | id2;
            if (this.id12 != id12) {
                return Long.compare(this.id12, id12);
            }
            return this.id3 - id3;
        }
    }
}
