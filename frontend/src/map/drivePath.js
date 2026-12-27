// 使用局部米制坐标，东为 X，北为负 Z。相机和车辆共用同一套距离刻度。
export function drivePath(samples) {
  if (samples.length < 2) {
    return null
  }
  const origin = samples[0]
  const scale = 111320 * Math.cos(origin.lat * Math.PI / 180)
  const project = ([lon, lat]) => [(lon - origin.lon) * scale, (origin.lat - lat) * 111320]
  const segments = []
  let length = 0
  let previous
  for (const sample of samples) {
    const point = project([sample.lon, sample.lat])
    if (previous && !sample.breakBefore) {
      const dx = point[0] - previous[0]
      const dz = point[1] - previous[1]
      const meters = Math.hypot(dx, dz)
      if (meters > 0) {
        segments.push({ start: previous, end: point, offset: length, meters, heading: Math.atan2(dx, dz) })
        length += meters
      }
    }
    previous = point
  }
  if (!segments.length) {
    return null
  }

  // 进度按累计里程定位，不连接断点，也不把断点之间的跳跃计入里程。
  function at(distance) {
    let lo = 0
    let hi = segments.length - 1
    while (lo < hi) {
      const mid = Math.ceil((lo + hi) / 2)
      if (segments[mid].offset <= distance) {
        lo = mid
      } else {
        hi = mid - 1
      }
    }
    const { start, end, offset, meters, heading } = segments[lo]
    const t = Math.min(1, Math.max(0, (distance - offset) / meters))
    const x = start[0] + (end[0] - start[0]) * t
    const z = start[1] + (end[1] - start[1]) * t
    return { x, z, heading, lon: origin.lon + x / scale, lat: origin.lat - z / 111320 }
  }
  return { segments, length, at, project, scale }
}
