package org.civicgis.service.impl;

import java.util.List;
import org.civicgis.domain.LoadedRoad;
import org.civicgis.domain.RoadMatcher;
import org.civicgis.domain.RoadMatcher.Coordinate;
import org.civicgis.dto.RoadMatch.CandidateResult;
import org.civicgis.dto.RoadMatch.Result;
import org.civicgis.dto.RoadMatch.SearchArea;
import org.civicgis.dto.RoadMatch.Window;
import org.civicgis.mapper.RoadMapper;
import org.civicgis.service.RoadMatchService;
import org.civicgis.validation.Rules;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
@Profile("postgis")
public class RoadMatchServiceImpl implements RoadMatchService {
    private static final int MAX_ROADS = 2_000;
    private static final double WINDOW_SPAN_DEGREES = 0.006;
    private static final double SEARCH_MARGIN_DEGREES = 0.006;

    private final RoadMapper roads;
    private final JsonMapper json;

    RoadMatchServiceImpl(RoadMapper roads, JsonMapper json) {
        this.json = json;
        this.roads = roads;
    }

    @Override
    public Result match(Window input) {
        List<Coordinate> points = input.points().stream().map(sample -> {
            Rules.point(sample.lon(), sample.lat());
            return new Coordinate(sample.lon(), sample.lat());
        }).toList();
        List<Coordinate> window = recentWindow(points);
        Coordinate current = window.get(window.size() - 1);
        var rows = roads.matchingRoads(searchBounds(window));
        if (rows.size() > MAX_ROADS) {
            throw Rules.bad("匹配窗口中的路网过密");
        }
        return evaluate(input, current, window, RoadConverter.load(rows, json));
    }

    private Rules.Bbox searchBounds(List<Coordinate> window) {
        var lon = window.stream().mapToDouble(Coordinate::lon).summaryStatistics();
        var lat = window.stream().mapToDouble(Coordinate::lat).summaryStatistics();
        // 查询范围多留一圈道路用于计算绕行距离，候选半径仍由匹配器按米判断。
        double margin = SEARCH_MARGIN_DEGREES;
        return new Rules.Bbox(lon.getMin() - margin, lat.getMin() - margin,
                lon.getMax() + margin, lat.getMax() + margin);
    }

    // 从当前点向前回溯，遇到超出窗口的历史点就停止。
    private List<Coordinate> recentWindow(List<Coordinate> points) {
        Coordinate current = points.get(points.size() - 1);
        int start = points.size() - 1;
        while (start > 0 && Math.abs(points.get(start - 1).lon() - current.lon()) <= WINDOW_SPAN_DEGREES
                && Math.abs(points.get(start - 1).lat() - current.lat()) <= WINDOW_SPAN_DEGREES) {
            start--;
        }
        return points.subList(start, points.size());
    }

    private Result evaluate(Window input, Coordinate current, List<Coordinate> window, List<LoadedRoad> loaded) {
        int radius = input.radiusMeters() == null ? RoadMatcher.DEFAULT_RADIUS_METERS : input.radiusMeters();
        var searchArea = new SearchArea(current, radius);
        double sigma = input.sigmaMeters() == null ? RoadMatcher.DEFAULT_SIGMA_METERS : input.sigmaMeters();
        double beta = input.betaMeters() == null ? RoadMatcher.DEFAULT_BETA_METERS : input.betaMeters();
        var network = loaded.stream().map(LoadedRoad::road).toList();
        var matcher = new RoadMatcher(current, network, radius, sigma, beta);
        var evaluated = matcher.matchCurrent(window);

        if (evaluated.selected() == null) {
            return new Result(null, null, null, null, null, List.of(), 0, searchArea);
        }
        List<CandidateResult> candidates = evaluated.candidates().stream().map(score -> {
            var match = score.match();
            LoadedRoad road = loaded.stream()
                    .filter(entry -> entry.road().id() == match.roadId())
                    .findFirst()
                    .orElseThrow();
            return new CandidateResult(match.roadId(), road.name(), match.coordinate(), match.offsetMeters(),
                    score.probability(), score.reachable(), road.geometry());
        }).toList();
        CandidateResult selected = candidates.get(0);
        return new Result(selected.roadId(), selected.roadName(), selected.snapped(), selected.offsetMeters(), selected.geometry(),
                candidates, evaluated.pointsUsed(), searchArea);
    }
}
