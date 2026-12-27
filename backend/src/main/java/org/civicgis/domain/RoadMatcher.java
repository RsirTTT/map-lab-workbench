package org.civicgis.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

public final class RoadMatcher {
    private static final double METERS_PER_DEGREE = 111_195;
    public static final int DEFAULT_RADIUS_METERS = 60;
    private static final int CANDIDATES = 6;
    public static final double DEFAULT_SIGMA_METERS = 12;
    public static final double DEFAULT_BETA_METERS = 15;
    private final double sigmaMeters;
    private final double betaMeters;
    private final double radiusMeters;
    private final double longitudeScale;
    private final Coordinate origin;
    private final List<Edge> edges = new ArrayList<>();
    private final Map<Long, List<Hop>> graph = new HashMap<>();

    public record Coordinate(double lon, double lat) {}
    public record Road(long id, String direction, List<Long> nodes, List<Coordinate> coordinates) {
        // 正向以 OSM 节点顺序为准，-1 表示只允许逆序通行。
        boolean allowsForward() {
            return !"-1".equals(direction);
        }

        boolean allowsReverse() {
            return !List.of("yes", "true", "1").contains(direction);
        }
    }

    public record Match(long roadId, Coordinate coordinate, double offsetMeters) {}
    public record CandidateScore(Match match, double probability, boolean reachable) {}
    public record Evaluation(Match selected, List<CandidateScore> candidates, int pointsUsed) {}
    private record XY(double x, double y) {
        double distance(XY other) {
            return Math.hypot(x - other.x, y - other.y);
        }
    }
    private record Edge(Road road, int index, long from, long to, XY a, XY b, double length,
                        boolean forward, boolean reverse) {}
    private record Candidate(Edge edge, double fraction, double offset) {}
    private record Hop(long node, double distance) {}
    private record State(Candidate candidate, double cost) {}

    public RoadMatcher(Coordinate origin, List<Road> roads, int radiusMeters) {
        this(origin, roads, radiusMeters, DEFAULT_SIGMA_METERS, DEFAULT_BETA_METERS);
    }

    public RoadMatcher(Coordinate origin, List<Road> roads, int radiusMeters, double sigmaMeters, double betaMeters) {
        this.sigmaMeters = sigmaMeters;
        this.betaMeters = betaMeters;
        this.origin = origin;
        this.radiusMeters = radiusMeters;
        longitudeScale = METERS_PER_DEGREE * Math.cos(Math.toRadians(origin.lat));
        for (Road road : roads) {
            addRoad(road);
        }
    }

    private void addRoad(Road road) {
        boolean forward = road.allowsForward();
        boolean reverse = road.allowsReverse();
        for (int i = 0; i + 1 < road.nodes.size(); i++) {
            XY a = project(road.coordinates.get(i));
            XY b = project(road.coordinates.get(i + 1));
            double length = a.distance(b);
            long from = road.nodes.get(i);
            long to = road.nodes.get(i + 1);
            if (length > 0) {
                edges.add(new Edge(road, i, from, to, a, b, length, forward, reverse));
            }
            if (forward) {
                graph.computeIfAbsent(from, node -> new ArrayList<>()).add(new Hop(to, length));
            }
            if (reverse) {
                graph.computeIfAbsent(to, node -> new ArrayList<>()).add(new Hop(from, length));
            }
        }
    }

    record Snap(Match match, int segment, double fraction, long node) {}

    // 路径规划需要保留投影落在哪一小段。恰好落在路口时直接使用共享节点。
    Snap snap(Coordinate point, long virtualNode) {
        var nearby = candidates(project(point));
        if (nearby.isEmpty()) {
            return null;
        }
        Candidate best = nearby.get(0);
        long node = best.fraction == 0 ? best.edge.from : best.fraction == 1 ? best.edge.to : virtualNode;
        return new Snap(toMatch(best), best.edge.index, best.fraction, node);
    }

    double meters(Coordinate a, Coordinate b) {
        return project(a).distance(project(b));
    }

    public Evaluation matchCurrent(List<Coordinate> points) {
        List<State> reachable = List.of();
        List<State> current = List.of();
        XY previousPoint = null;
        int pointsUsed = 0;

        for (Coordinate observation : points) {
            XY point = project(observation);
            List<Candidate> nearby = candidates(point);
            current = reachable.isEmpty()
                    ? List.of()
                    : transitionScores(reachable, nearby, previousPoint.distance(point));

            // 不可达候选仍可在界面展示，但不能作为下一个点的前驱。
            reachable = current.stream().filter(state -> Double.isFinite(state.cost)).toList();
            if (reachable.isEmpty()) {
                // 首点或所有转移均不可达时，从当前观测重新开始。
                current = nearby.stream().map(candidate -> new State(candidate, emission(candidate))).toList();
                reachable = current;
                pointsUsed = current.isEmpty() ? 0 : 1;
            } else {
                pointsUsed++;
            }
            previousPoint = point;
        }
        return rankCandidates(current, pointsUsed);
    }

    // 对每个候选保留代价最低的前驱。距离差越大，指数分布对应的转移代价越高。
    private List<State> transitionScores(List<State> previous, List<Candidate> nearby, double directMeters) {
        double maxRouteMeters = Math.min(750, Math.max(100, directMeters * 3 + 60));
        // 相邻两次观测间的所有候选共用同一距离上限，可按出发节点复用最短路。
        Map<Long, Map<Long, Double>> distances = new HashMap<>();
        var scores = new ArrayList<State>();
        for (Candidate candidate : nearby) {
            double bestCost = Double.POSITIVE_INFINITY;
            for (State state : previous) {
                double routeMeters = routeDistance(state.candidate, candidate, maxRouteMeters, distances);
                if (routeMeters <= maxRouteMeters) {
                    double transition = Math.abs(routeMeters - directMeters) / betaMeters;
                    bestCost = Math.min(bestCost, state.cost + transition);
                }
            }
            scores.add(new State(candidate, bestCost + emission(candidate)));
        }
        return scores;
    }

    private Evaluation rankCandidates(List<State> evaluated, int pointsUsed) {
        if (evaluated.isEmpty()) {
            return new Evaluation(null, List.of(), 0);
        }

        // 同一道路可能命中多个形状段，只保留最低代价，再归一化为相对得分。
        var seen = new HashSet<Long>();
        List<State> ranked = evaluated.stream().sorted(Comparator.comparingDouble(State::cost))
                .filter(state -> seen.add(state.candidate.edge.road.id)).toList();
        double minCost = ranked.get(0).cost;
        double weightSum = ranked.stream().mapToDouble(state -> Math.exp(minCost - state.cost)).sum();
        List<CandidateScore> scored = ranked.stream().map(state -> new CandidateScore(
                toMatch(state.candidate), Math.exp(minCost - state.cost) / weightSum, Double.isFinite(state.cost))).toList();
        return new Evaluation(scored.get(0).match, scored, pointsUsed);
    }

    private static Match toMatch(Candidate best) {
        Coordinate a = best.edge.road.coordinates.get(best.edge.index);
        Coordinate b = best.edge.road.coordinates.get(best.edge.index + 1);
        return new Match(best.edge.road.id, new Coordinate(
                a.lon + (b.lon - a.lon) * best.fraction,
                a.lat + (b.lat - a.lat) * best.fraction), best.offset);
    }

    // 高斯观测项的负对数，省去同一窗口中所有候选共享的常数。
    private double emission(Candidate candidate) {
        double error = candidate.offset / sigmaMeters;
        return error * error / 2;
    }

    private XY project(Coordinate coordinate) {
        return new XY((coordinate.lon - origin.lon) * longitudeScale,
                (coordinate.lat - origin.lat) * METERS_PER_DEGREE);
    }

    private List<Candidate> candidates(XY point) {
        var matches = new ArrayList<Candidate>();
        for (Edge edge : edges) {
            if (point.x < Math.min(edge.a.x, edge.b.x) - radiusMeters || point.x > Math.max(edge.a.x, edge.b.x) + radiusMeters
                    || point.y < Math.min(edge.a.y, edge.b.y) - radiusMeters || point.y > Math.max(edge.a.y, edge.b.y) + radiusMeters) {
                continue;
            }
            double dx = edge.b.x - edge.a.x;
            double dy = edge.b.y - edge.a.y;
            double fraction = Math.max(0, Math.min(1,
                    ((point.x - edge.a.x) * dx + (point.y - edge.a.y) * dy) / (dx * dx + dy * dy)));
            double offset = point.distance(new XY(edge.a.x + fraction * dx, edge.a.y + fraction * dy));
            if (offset <= radiusMeters) {
                matches.add(new Candidate(edge, fraction, offset));
            }
        }
        return matches.stream().sorted(Comparator.comparingDouble(Candidate::offset)).limit(CANDIDATES).toList();
    }

    private double routeDistance(Candidate from, Candidate to, double limit, Map<Long, Map<Long, Double>> cache) {
        Edge edge = from.edge;
        double minimum = Double.POSITIVE_INFINITY;
        double delta = to.fraction - from.fraction;
        boolean alongAllowedDirection = delta == 0 || (delta > 0 && edge.forward) || (delta < 0 && edge.reverse);
        if (edge == to.edge && alongAllowedDirection) {
            minimum = Math.abs(delta) * edge.length;
        }
        for (Hop out : endpoints(from, true)) {
            var distances = cache.computeIfAbsent(out.node, node -> shortestDistances(node, limit));
            for (Hop in : endpoints(to, false)) {
                minimum = Math.min(minimum, out.distance + distances.getOrDefault(in.node, Double.POSITIVE_INFINITY) + in.distance);
            }
        }
        return minimum;
    }

    private static List<Hop> endpoints(Candidate candidate, boolean exiting) {
        var result = new ArrayList<Hop>(2);
        Edge edge = candidate.edge;
        double fraction = candidate.fraction;
        if ((exiting ? edge.reverse : edge.forward) || fraction == 0) {
            result.add(new Hop(edge.from, edge.length * fraction));
        }
        if ((exiting ? edge.forward : edge.reverse) || fraction == 1) {
            result.add(new Hop(edge.to, edge.length * (1 - fraction)));
        }
        return result;
    }

    private Map<Long, Double> shortestDistances(long start, double limit) {
        var distances = new HashMap<Long, Double>();
        var queue = new PriorityQueue<>(Comparator.comparingDouble(Hop::distance));
        distances.put(start, 0.0);
        queue.add(new Hop(start, 0));
        while (!queue.isEmpty()) {
            Hop next = queue.remove();
            if (next.distance > distances.get(next.node)) {
                continue;
            }
            for (Hop edge : graph.getOrDefault(next.node, List.of())) {
                double distance = next.distance + edge.distance;
                if (distance <= limit && distance < distances.getOrDefault(edge.node, Double.POSITIVE_INFINITY)) {
                    distances.put(edge.node, distance);
                    queue.add(new Hop(edge.node, distance));
                }
            }
        }
        return distances;
    }
}
