import { api, query } from './http.js'

export function listTracks(before, signal) {
  return api(before === undefined ? '/tracks' : '/tracks?' + query({ before }), { signal })
}

export function loadSamples(id, signal) {
  return api('/tracks/' + id, { signal })
}

export function saveTrackSamples(name, samples, signal) {
  return api('/tracks', { method: 'POST', body: { name, samples }, signal })
}
