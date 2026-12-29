// Onibi's public read-only metadata gateway. Only the server authenticates to TMDb.
const ORIGIN = 'https://api.themoviedb.org/3'
const VERSION = 1
const id = /^[1-9]\d{0,9}$/
const year = /^(18|19|20|21|22)\d{2}$/
const boundedNumber = /^\d{1,5}$/
const dates = /^(18|19|20|21|22)\d{2}-\d\d-\d\d$/
const sort = /^(popularity|vote_average|first_air_date|primary_release_date|name|title)\.(asc|desc)$/
const language = /^[a-z]{2,3}$/
const ids = /^[1-9]\d{0,9}([|,][1-9]\d{0,9}){0,39}$/
const page = v => /^[1-9]\d{0,2}$/.test(v) && Number(v) <= 500
function date(v) {
  if (!dates.test(v)) return false
  const value = new Date(v + 'T00:00:00Z')
  return Number.isFinite(value.getTime()) && value.toISOString().startsWith(v)
}

const common = {
  page, sort_by: v => sort.test(v), with_genres: v => ids.test(v),
  with_watch_providers: v => ids.test(v), watch_region: v => /^(US|GB)$/.test(v),
  with_original_language: v => language.test(v),
  'with_runtime.gte': v => boundedNumber.test(v),
  'with_runtime.lte': v => boundedNumber.test(v),
  'vote_average.gte': v => /^(10|[0-9](\.\d)?)$/.test(v)
}
const tv = { ...common, with_networks: v => id.test(v), first_air_date_year: v => year.test(v),
  'first_air_date.gte': date, 'first_air_date.lte': date }
const movie = { ...common, primary_release_year: v => year.test(v),
  'primary_release_date.gte': date, 'primary_release_date.lte': date }
const search = { page, query: v => v.trim().length > 0 && v.length <= 200 && !/[\x00-\x1f\x7f]/.test(v) }
const details = { append_to_response: v => ['external_ids','external_ids,images'].includes(v) }

function rules(path) {
  if (path === '/discover/tv') return tv
  if (path === '/discover/movie') return movie
  if (/^\/search\/(multi|movie|tv)$/.test(path)) return search
  if (/^\/watch\/providers\/(movie|tv)$/.test(path)) return {}
  if (/^\/trending\/(movie|tv)\/week$/.test(path)) return { page }
  if (/^\/(movie|tv)\/[1-9]\d{0,9}$/.test(path)) return details
  if (/^\/tv\/[1-9]\d{0,9}\/season\/\d{1,5}$/.test(path)) return {}
  if (/^\/(movie|tv)\/[1-9]\d{0,9}\/recommendations$/.test(path)) return { page }
  return null
}

function json(data, status = 200, cacheable = false, retry = null) {
  const headers = {
    'cache-control': cacheable ? 'public, max-age=60, s-maxage=300' : 'no-store',
    'content-security-policy': "default-src 'none'; frame-ancestors 'none'",
    'x-content-type-options': 'nosniff', 'referrer-policy': 'no-referrer'
  }
  if (retry && /^\d{1,4}$/.test(retry) && Number(retry) <= 3600) headers['retry-after'] = retry
  return Response.json(data, { status, headers })
}
const error = (message, status, retry) => json({error: message}, status, false, retry)

export async function serve(request, token, send = fetch) {
  if (request.method !== 'GET') return error('GET required', 405)
  if (request.url.length > 4096) return error('Request too large', 414)
  const input = new URL(request.url).searchParams
  if (input.getAll('path').length !== 1) return error('One path required', 400)
  const path = input.get('path')
  input.delete('path')
  if (path === '/onibi/status' && !input.size) {
    return json({service: 'onibi-metadata', version: VERSION, configured: Boolean(token)})
  }
  if (path === '/onibi/catalogue' && !input.size) {
    return token ? json({version: VERSION}) : error('Metadata service not configured', 503)
  }
  const allowed = rules(path)
  if (!allowed) return error('Unsupported metadata path', 400)
  const params = new URLSearchParams()
  for (const [name, value] of input) {
    if (!Object.hasOwn(allowed, name) || params.has(name) || !allowed[name](value))
      return error('Invalid catalogue filter', 400)
    params.set(name, value)
  }
  if (allowed === search && !params.has('query')) return error('Search text required', 400)
  if (params.has('with_watch_providers') !== params.has('watch_region'))
    return error('A provider and region must be supplied together', 400)
  if (!token) return error('Metadata service not configured', 503)
  params.set('language', 'en-US')
  if (allowed === search || allowed === tv || allowed === movie) params.set('include_adult', 'false')
  try {
    const response = await send(ORIGIN + path + '?' + params, {
      headers: { Authorization: 'Bearer ' + token, Accept: 'application/json' },
      redirect: 'error', signal: AbortSignal.timeout(10000)
    })
    if (response.status === 429) return error('TMDb rate limit', 429, response.headers.get('retry-after'))
    if (response.status === 404) return error('Title unavailable', 404)
    if (response.status === 401 || response.status === 403) return error('Metadata credentials unavailable', 503)
    if (!response.ok) return error('Metadata request failed', 502)
    const data = await response.json()
    if (data === null || typeof data !== 'object' || Array.isArray(data) || data.success === false)
      return error('Unexpected metadata', 502)
    return json(data, 200, allowed !== search)
  } catch {
    return error('Metadata temporarily unavailable', 502)
  }
}

export default {
  fetch(request) {
    return serve(request, process.env.TMDB_READ_TOKEN?.trim())
  }
}
