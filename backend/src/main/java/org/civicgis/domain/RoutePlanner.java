package org.civicgis.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import org.civicgis.domain.RoadMatcher.Coordinate;
import org.civicgis.domain.RoadMatcher.Snap;
import org.civicgis.dto.Route;
import org.civicgis.validation.Rules;

public final class RoutePlanner {
    private static final int SNAP_RADIUS_METERS = 80;
    private static final int MAX_SEARCHES = 128;
    private static final int MAX_EXPANDED_STATES = 500_000;

    public record Turn(long from, long via, long to, String kind) {}
    private record Edge(long to, long way, double meters) {}
    // 同一路口从不同方向驶入时，可选出口可能不同，因此搜索状态需要记录来路。
    private record State(long node, long from, long way) {}
    private record Step(State state, double cost, double priority) {}

    private final Map<Long, List<Edge>> graph = new HashMap<>();
    private final Map<Long, List<State>> incoming = new HashMap<>();
    private final Map<Long, Coordinate> positions = new HashMap<>();
    private final Map<Long, String> names = new HashMap<>();
    private final Map<Long, List<Turn>> rules = new HashMap<>();
    private final RoadMatcher network;
    private final Snap start;
    private final Snap end;

    public RoutePlanner(List<LoadedRoad> roads, List<Turn> turns, Coordinate origin, Coordinate destination) {
        network = new RoadMatcher(origin, roads.stream().map(LoadedRoad::road).toList(), SNAP_RADIUS_METERS);
        start = network.snap(origin, -1);
        end = network.snap(destination, -2);
        if (start == null || end == null) {
            throw Rules.bad((start == null ? "起点" : "终点") + "附近 " + SNAP_RADIUS_METERS
                    + " 米内没有可用道路，请调整位置或下载路网");
        }
        if (network.meters(start.match().coordinate(), end.match().coordinate()) < 1) {
            throw Rules.bad("起终点吸附后过近，请重新选点");
        }
        for (var turn : turns) {
            rules.computeIfAbsent(turn.via, key -> new ArrayList<>()).add(turn);
        }
        for (var loaded : roads) {
            addRoad(loaded);
        }
    }

    // 在起终点投影位置分割有向边。同一小段上的两个投影必须按沿线顺序处理。
    private void addRoad(LoadedRoad loaded) {
        var road = loaded.road();
        names.put(road.id(), loaded.name());
        boolean forward = road.allowsForward();
        boolean reverse = road.allowsReverse();
        for (int i = 0; i < road.nodes().size(); i++) {
            positions.put(road.nodes().get(i), road.coordinates().get(i));
        }
        var cuts = List.of(start, end).stream()
                .filter(s -> s.node() < 0 && s.match().roadId() == road.id())
                .sorted(Comparator.comparingDouble(Snap::fraction)).toList();
        for (int i = 0; i + 1 < road.nodes().size(); i++) {
            long from = road.nodes().get(i);
            for (Snap cut : cuts) {
                if (cut.segment() != i) {
                    continue;
                }
                positions.put(cut.node(), cut.match().coordinate());
                connect(from, cut.node(), road.id(), forward, reverse);
                from = cut.node();
            }
            connect(from, road.nodes().get(i + 1), road.id(), forward, reverse);
        }
    }

    private void connect(long a, long b, long way, boolean forward, boolean reverse) {
        double meters = network.meters(positions.get(a), positions.get(b));
        if (forward) {
            arc(a, b, way, meters);
        }
        if (reverse) {
            arc(b, a, way, meters);
        }
    }

    private void arc(long from, long to, long way, double meters) {
        graph.computeIfAbsent(from, key -> new ArrayList<>()).add(new Edge(to, way, meters));
        incoming.computeIfAbsent(to, key -> new ArrayList<>()).add(new State(to, from, way));
    }

    private boolean permitted(State at, Edge next) {
        if (at.from == next.to) {
            return false; // 不在形状点原地掉头绕过禁转
        }
        boolean hasOnlyRestriction = false;
        boolean matchesAllowedExit = false;
        for (Turn turn : rules.getOrDefault(at.node, List.of())) {
            if (turn.from != at.way) {
                continue;
            }
            if (turn.kind.equals("no_u_turn") && turn.from == turn.to) {
                continue;
            }
            if (turn.kind.startsWith("only_")) {
                hasOnlyRestriction = true;
                matchesAllowedExit |= turn.to == next.way;
            } else if (turn.to == next.way) {
                return false;
            }
        }
        return !hasOnlyRestriction || matchesAllowedExit;
    }

    public Route.Result plan(int unsupported) {
        return plan(unsupported, Route.Algorithm.DIJKSTRA, 1);
    }

    public Route.Result plan(int unsupported, Route.Algorithm algorithm, int limit) {
        return plan(unsupported, algorithm, limit, Route.Strategy.PENALTY);
    }

    private static final class Stats {
        final Set<Long> nodes = new HashSet<>();
        int expanded;
        int searches;
        boolean truncated;
    }

    public Route.Result plan(int unsupported, Route.Algorithm algorithm, int limit, Route.Strategy strategy) {
        long begin = System.nanoTime();
        var stats = new Stats();
        var origin = new State(start.node(), 0, 0);
        var first = search(algorithm, origin, Map.of(), Set.of(), Set.of(), stats);
        if (first.isEmpty()) {
            throw Rules.bad("局部路网中没有可达路线，请核对单行方向或补充周边路网");
        }
        var options = new ArrayList<Route.Option>();
        options.add(option(first));
        if (limit > 1) {
            if (strategy == Route.Strategy.YEN) {
                yen(algorithm, first, limit, options, stats);
            } else {
                penalize(algorithm, first, limit, options, stats);
            }
        }
        options.sort(Comparator.comparingDouble(Route.Option::meters));
        var best = options.get(0);
        int count = rules.values().stream().mapToInt(List::size).sum();
        return new Route.Result(start.match(), end.match(), best.meters(), best.path(), best.legs(),
                count, unsupported, List.copyOf(options.subList(1, options.size())),
                (System.nanoTime() - begin) / 1e6, stats.expanded, stats.nodes.size(), stats.truncated);
    }

    // 惩罚只影响搜索时的边权。展示和筛选仍使用道路的实际长度。
    private void penalize(Route.Algorithm algorithm, List<State> states, int limit,
                          List<Route.Option> options, Stats stats) {
        var penalties = new HashMap<State, Integer>();
        for (int attempt = 1; attempt < 5 && options.size() < limit; attempt++) {
            for (int i = 1; i < states.size(); i++) {
                penalties.merge(states.get(i), 1, Integer::sum);
            }
            states = search(algorithm, states.get(0), penalties, Set.of(), Set.of(), stats);
            if (states.isEmpty()) {
                break;
            }
            var candidate = option(states);
            if (candidate.meters() > 2 * options.get(0).meters() || repeatsNode(states)) {
                continue;
            }
            if (options.stream().noneMatch(o -> o.path().equals(candidate.path()))) {
                options.add(candidate);
            }
        }
    }

    private boolean repeatsNode(List<State> states) {
        return states.stream().map(State::node).distinct().count() < states.size();
    }

    private record Candidate(List<State> states, Route.Option option) {}

    // Yen 保留跨轮次候选堆。分叉点保留来向，避免在拼接处绕过禁转。
    private void yen(Route.Algorithm algorithm, List<State> first, int limit,
                     List<Route.Option> options, Stats stats) {
        var accepted = new ArrayList<List<State>>();
        accepted.add(first);
        var seen = new HashSet<List<Coordinate>>();
        seen.add(options.get(0).path());
        var candidates = new PriorityQueue<>(Comparator.comparingDouble((Candidate c) -> c.option.meters()));
        while (options.size() < limit) {
            var path = accepted.get(accepted.size() - 1);
            var blocked = new HashSet<Long>();
            var shared = new ArrayList<>(accepted);
            for (int i = 0; i < path.size() - 1; i++) {
                var spur = path.get(i);
                if (i > 0) {
                    blocked.add(path.get(i - 1).node);
                }
                var excluded = new HashSet<State>();
                int index = i;
                shared.removeIf(prior -> prior.size() <= index + 1 || !prior.get(index).equals(spur));
                for (var prior : shared) {
                    excluded.add(prior.get(i + 1));
                }
                if (graph.get(spur.node).stream().noneMatch(e -> permitted(spur, e) && !blocked.contains(e.to)
                        && !excluded.contains(new State(e.to, spur.node, e.way)))) {
                    continue;
                }
                var suffix = search(algorithm, spur, Map.of(), blocked, excluded, stats);
                if (stats.truncated) {
                    return;
                }
                if (suffix.isEmpty()) {
                    continue;
                }
                var combined = new ArrayList<>(path.subList(0, i));
                combined.addAll(suffix);
                if (repeatsNode(combined)) {
                    continue;
                }
                var candidate = option(combined);
                if (seen.add(candidate.path())) {
                    candidates.add(new Candidate(combined, candidate));
                }
            }
            if (candidates.isEmpty()) {
                break;
            }
            var next = candidates.remove();
            accepted.add(next.states);
            options.add(next.option);
        }
    }

    private static final class Frontier {
        final PriorityQueue<Step> queue = new PriorityQueue<>(Comparator.comparingDouble(Step::priority));
        final Map<State, Double> costs = new HashMap<>();
        final Map<State, State> links = new HashMap<>();

        void offer(State state, State parent, double cost, double estimate) {
            if (cost >= costs.getOrDefault(state, Double.POSITIVE_INFINITY)) {
                return;
            }
            costs.put(state, cost);
            if (parent != null) {
                links.put(state, parent);
            }
            queue.add(new Step(state, cost, cost + estimate));
        }
    }

    // 双向 A* 用互为相反数的平衡势，队首优先级之和是未完成路径的下界。
    private double potential(Route.Algorithm algorithm, State origin, State at) {
        if (algorithm == Route.Algorithm.DIJKSTRA || algorithm == Route.Algorithm.BI_DIJKSTRA) {
            return 0;
        }
        var point = positions.get(at.node);
        double remaining = network.meters(point, positions.get(end.node()));
        return algorithm == Route.Algorithm.ASTAR ? remaining
                : (remaining - network.meters(point, positions.get(origin.node))) / 2;
    }

    // 每次搜索的限制只在本次调用中有效。Yen 禁用节点和边，惩罚法只调整边权。
    private record SearchContext(Route.Algorithm algorithm, State origin, Map<State, Integer> penalties,
                                 Set<Long> blockedNodes, Set<State> excludedEdges) {
        double weightedMeters(State edge, double meters) {
            return meters * (1 + penalties.getOrDefault(edge, 0));
        }
    }

    private List<State> search(Route.Algorithm algorithm, State origin, Map<State, Integer> penalties,
                               Set<Long> blocked, Set<State> excluded, Stats stats) {
        if (++stats.searches > MAX_SEARCHES) {
            stats.truncated = true;
            return List.of();
        }
        var context = new SearchContext(algorithm, origin, penalties, blocked, excluded);
        boolean dual = algorithm == Route.Algorithm.BI_DIJKSTRA || algorithm == Route.Algorithm.BI_ASTAR;
        var forward = new Frontier();
        var reverse = new Frontier();
        forward.offer(origin, null, 0, potential(algorithm, origin, origin));
        if (dual) {
            for (var goal : incoming.getOrDefault(end.node(), List.of())) {
                reverse.offer(goal, null, 0, -potential(algorithm, origin, goal));
            }
        }
        State meeting = null;
        double best = Double.POSITIVE_INFINITY;
        while (!forward.queue.isEmpty() && (!dual || !reverse.queue.isEmpty())) {
            if (dual && forward.queue.peek().priority + reverse.queue.peek().priority >= best) {
                break;
            }
            boolean back = dual && forward.queue.peek().priority > reverse.queue.peek().priority;
            var side = back ? reverse : forward;
            var step = side.queue.remove();
            var at = step.state;
            if (step.cost > side.costs.get(at)) {
                continue;
            }
            // 主路线完成后，备选方案共享剩余的搜索预算。
            if (stats.searches > 1 && stats.expanded >= MAX_EXPANDED_STATES) {
                stats.truncated = true;
                return List.of();
            }
            stats.expanded++;
            stats.nodes.add(at.node);
            if (!dual && at.node == end.node()) {
                meeting = at;
                break;
            }
            if (dual) {
                double joined = step.cost + (back ? forward : reverse).costs.getOrDefault(at, Double.POSITIVE_INFINITY);
                if (joined < best) {
                    best = joined;
                    meeting = at;
                }
            }
            if (back) {
                expandReverse(context, reverse, step);
            } else {
                expandForward(context, forward, step);
            }
        }
        return reconstructPath(meeting, forward, reverse);
    }

    private void expandForward(SearchContext context, Frontier forward, Step step) {
        State at = step.state;
        for (Edge edge : graph.getOrDefault(at.node, List.of())) {
            if (context.blockedNodes.contains(edge.to) || !permitted(at, edge)) {
                continue;
            }
            var next = new State(edge.to, at.node, edge.way);
            if (context.excludedEdges.contains(next)) {
                continue;
            }
            double cost = step.cost + context.weightedMeters(next, edge.meters);
            forward.offer(next, at, cost, potential(context.algorithm, context.origin, next));
        }
    }

    private void expandReverse(SearchContext context, Frontier reverse, Step step) {
        State at = step.state;
        State origin = context.origin;
        if (at.equals(origin) || context.blockedNodes.contains(at.from) || context.excludedEdges.contains(at)) {
            return;
        }
        // 反搜沿入边回溯，转向和惩罚仍按车辆实际行驶方向计算。
        double meters = network.meters(positions.get(at.from), positions.get(at.node));
        var edge = new Edge(at.node, at.way, meters);
        double cost = step.cost + context.weightedMeters(at, meters);
        if (at.from == origin.node && permitted(origin, edge)) {
            reverse.offer(origin, at, cost, -potential(context.algorithm, origin, origin));
        }
        for (var prior : incoming.getOrDefault(at.from, List.of())) {
            if (permitted(prior, edge)) {
                reverse.offer(prior, at, cost, -potential(context.algorithm, origin, prior));
            }
        }
    }

    private List<State> reconstructPath(State meeting, Frontier forward, Frontier reverse) {
        if (meeting == null) {
            return List.of();
        }
        var states = new ArrayList<State>();
        for (var s = meeting; s != null; s = forward.links.get(s)) {
            states.add(s);
        }
        Collections.reverse(states);
        // 正向路径已包含汇合点，反向部分从下一节点开始拼接。
        for (var s = reverse.links.get(meeting); s != null; s = reverse.links.get(s)) {
            states.add(s);
        }
        return states;
    }

    private Route.Option option(List<State> states) {
        double meters = 0;
        var legs = new ArrayList<Route.Leg>();
        for (int i = 1; i < states.size(); i++) {
            State s = states.get(i);
            double length = network.meters(positions.get(s.from), positions.get(s.node));
            meters += length;
            if (!legs.isEmpty() && legs.get(legs.size() - 1).roadId() == s.way) {
                length += legs.remove(legs.size() - 1).meters();
            }
            legs.add(new Route.Leg(s.way, names.get(s.way), length));
        }
        var path = states.stream().map(s -> positions.get(s.node)).toList();
        return new Route.Option(meters, path, legs);
    }
}
