package org.civicgis.service.impl;

import java.util.ArrayList;
import java.util.List;
import org.civicgis.domain.LoadedRoad;
import org.civicgis.domain.RoadMatcher;
import org.civicgis.domain.RoadMatcher.Coordinate;
import org.civicgis.entity.RoadLinkEntity;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

// 匹配和规划共用同一套节点顺序，GeoJSON 中的第 i 个坐标对应第 i 个 OSM 节点。
final class RoadConverter {
    private RoadConverter() {}

    static List<LoadedRoad> load(List<RoadLinkEntity> rows, JsonMapper json) {
        return rows.stream().map(row -> toRoad(row, json)).toList();
    }

    private static LoadedRoad toRoad(RoadLinkEntity row, JsonMapper json) {
        JsonNode geometry = json.readTree(row.geometryJson());
        var coordinates = new ArrayList<Coordinate>();
        for (JsonNode pair : geometry.path("coordinates")) {
            coordinates.add(new Coordinate(pair.get(0).asDouble(), pair.get(1).asDouble()));
        }
        var road = new RoadMatcher.Road(row.id(), row.direction(), List.of(row.nodes()), List.copyOf(coordinates));
        return new LoadedRoad(road, row.name(), geometry);
    }
}
