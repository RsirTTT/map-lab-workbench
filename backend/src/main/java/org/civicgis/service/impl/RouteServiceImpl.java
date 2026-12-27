package org.civicgis.service.impl;

import java.util.ArrayList;
import java.util.List;
import org.civicgis.domain.RoadMatcher.Coordinate;
import org.civicgis.domain.RoutePlanner;
import org.civicgis.dto.Route;
import org.civicgis.mapper.RoadMapper;
import org.civicgis.service.RouteService;
import org.civicgis.validation.Rules;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
@Profile("postgis")
public class RouteServiceImpl implements RouteService {
    private static final double MAX_SPAN_DEGREES = 0.08;
    private static final double SEARCH_MARGIN_DEGREES = 0.01;
    private static final int MAX_ROADS = 5_000;
    private static final int MAX_NODES = 100_000;
    private static final int MAX_TURN_RULES = 5_000;

    private final RoadMapper roads;
    private final JsonMapper json;

    RouteServiceImpl(RoadMapper roads, JsonMapper json) {
        this.roads = roads;
        this.json = json;
    }

    @Override
    public Route.Result plan(Route.Request request) {
        int limit = request.maxRoutes() == null ? 1 : request.maxRoutes();
        if (limit < 1 || limit > 3) {
            throw Rules.bad("路线数量上限应为 1 到 3");
        }
        var algorithm = request.algorithm() == null ? Route.Algorithm.DIJKSTRA : request.algorithm();
        var strategy = request.strategy() == null ? Route.Strategy.PENALTY : request.strategy();
        var start = new Coordinate(request.start().lon(), request.start().lat());
        var end = new Coordinate(request.end().lon(), request.end().lat());
        var bounds = searchBounds(start, end);

        var rows = roads.routingRoads(bounds);
        if (rows.size() > MAX_ROADS || rows.stream().mapToLong(row -> row.nodes().length).sum() > MAX_NODES) {
            throw Rules.bad("局部路网过密，请缩短规划范围");
        }
        var rawRules = roads.turnRules(bounds);
        if (rawRules.size() > MAX_TURN_RULES) {
            throw Rules.bad("转向规则过多，请缩短规划范围");
        }

        var turns = parseTurns(rawRules);
        int unsupported = rawRules.size() - turns.size();
        var planner = new RoutePlanner(RoadConverter.load(rows, json), turns, start, end);
        return planner.plan(unsupported, algorithm, limit, strategy);
    }

    private Rules.Bbox searchBounds(Coordinate start, Coordinate end) {
        Rules.point(start.lon(), start.lat());
        Rules.point(end.lon(), end.lat());
        if (Math.abs(start.lon() - end.lon()) > MAX_SPAN_DEGREES
                || Math.abs(start.lat() - end.lat()) > MAX_SPAN_DEGREES) {
            throw Rules.bad("请缩短规划范围，起终点经纬跨度各不超过 0.08°");
        }
        double margin = SEARCH_MARGIN_DEGREES;
        return new Rules.Bbox(
                Math.min(start.lon(), end.lon()) - margin,
                Math.min(start.lat(), end.lat()) - margin,
                Math.max(start.lon(), end.lon()) + margin,
                Math.max(start.lat(), end.lat()) + margin);
    }

    // 仅支持两条道路经单个节点相接的规则。带条件或车辆例外的关系计入未支持数量。
    private List<RoutePlanner.Turn> parseTurns(List<String> rawRules) {
        var turns = new ArrayList<RoutePlanner.Turn>();
        for (String row : rawRules) {
            var rule = json.readTree(row);
            var tags = rule.path("tags");
            var members = rule.path("members");
            String kind = tags.path("restriction").asString("");
            if (tags.has("except") || tags.has("restriction:conditional") || members.size() != 3
                    || !(kind.startsWith("no_") || kind.startsWith("only_"))) {
                continue;
            }
            long from = 0;
            long via = 0;
            long to = 0;
            for (var member : members) {
                long id = member.path("ref").asLong();
                switch (member.path("role").asString() + "/" + member.path("type").asString()) {
                    case "from/way" -> from = id;
                    case "via/node" -> via = id;
                    case "to/way" -> to = id;
                }
            }
            if (from > 0 && via > 0 && to > 0) {
                turns.add(new RoutePlanner.Turn(from, via, to, kind));
            }
        }
        return turns;
    }
}
