import test from 'node:test'
import assert from 'node:assert/strict'
import { serve } from '../api/tmdb.js'

function request(path, params = {}, method = 'GET') {
  return new Request('https://example.org/api/tmdb?' + new URLSearchParams({path, ...params}), {
    method, headers:{authorization: 'Bearer visitor', cookie:'ignored=value'}
  })
}
const token = 'test-only'
async function query(path, params = {}, expected = {results:[]}) {
  const calls = []
  const output = await serve(request(path,params), token, async (target, options) => {
    calls.push(new URL(target))
    assert.deepEqual(options.headers,{Authorization:'Bearer '+token,Accept:'application/json'})
    assert.equal(options.redirect,'error')
    return Response.json(expected)
  })
  assert.equal(output.status,200)
  assert.deepEqual(await output.json(),expected)
  assert.equal(calls.length,1)
  const url=calls[0]
  assert.equal(url.origin,'https://api.themoviedb.org')
  assert.equal(url.pathname,'/3'+path)
  assert.equal(url.searchParams.get('language'),'en-US')
  assert.equal(url.searchParams.has('token'),false)
  for (const [key,val] of Object.entries(params)) assert.equal(url.searchParams.get(key),val)
  return {output,url}
}

test('the catalogue only advertises filter support when configured',async()=>{
  const noCall = async()=>{throw new Error('unexpected request')}
  const probe=request('/onibi/catalogue')
  assert.equal((await serve(probe,'',noCall)).status,503)
  assert.equal((await serve(request('/movie/550'),'',noCall)).status,503)
  assert.deepEqual(await (await serve(probe,token,noCall)).json(),{version:1})
  assert.deepEqual(await (await serve(request('/onibi/status'),'',noCall)).json(),
    {service:'onibi-metadata',version:1,configured:false})
})

test('preserves separate network and watch-provider identities, language and market',async()=>{
  for(const with_networks of ['2','18','3186','6783','1024'])
    await query('/discover/tv',{page:'3',with_networks,sort_by:'popularity.desc'})
  for(const kind of ['tv','movie']) {
    await query('/watch/providers/'+kind)
    for (const [watch_region,with_watch_providers] of [['GB','1899'],['US','1899|384']]){
      const {url}=await query('/discover/'+kind,{page:'500',watch_region,with_watch_providers,with_original_language:'es'})
      assert.equal(url.searchParams.has('with_networks'),false)
    }
  }
})

test('forwards every bundled regional provider and media combination',async()=>{
  // These are the raw regional provider rows, before Android groups featured plans.
  const {readFile}=await import('node:fs/promises')
  const text=await readFile(new URL('../../app/src/main/res/raw/provider_directory.tsv',import.meta.url),'utf8')
  const covered=new Set()
  for (const row of text.trim().split('\n')) {
    const [watch_region,with_watch_providers,,,flags]=row.split('\t')
    for (const flag of flags) {
      const kind=flag==='t'?'tv':'movie'
      await query('/discover/'+kind,{page:'2',watch_region,with_watch_providers})
      covered.add(kind+':'+watch_region+':'+with_watch_providers)
    }
  }
  assert.ok(covered.size>=670)
})

test('dates, years, sort and runtime windows are forwarded without dropping filters',async()=>{
  for(const [kind,date,year] of [['tv','first_air_date','first_air_date_year'],['movie','primary_release_date','primary_release_year']]){
    await query('/discover/'+kind,{page:'1',with_genres:'18',[date+'.gte']:'2024-02-01',[date+'.lte']:'2024-02-29',sort_by:date+'.desc'})
    await query('/discover/'+kind,{page:'12',[year]:'2025','with_runtime.gte':'0','with_runtime.lte':'0',sort_by:'popularity.asc'})
    await query('/trending/'+kind+'/week')
    await query('/'+kind+'/550',{append_to_response:'external_ids,images'},{id:550})
    await query('/'+kind+'/550/recommendations',{page:'3'})
  }
  await query('/tv/1399/season/0')
})

test('mixed and typed searches stay private, preserve characters and exclude adult results',async()=>{
  for (const type of ['tv','movie','multi']){
    const {url,output}=await query('/search/'+type,{query:'A + B & C? 日本語'})
    assert.equal(url.searchParams.get('include_adult'),'false')
    assert.equal(output.headers.get('cache-control'),'no-store')
  }
})

test('invalid requests are rejected before any upstream call',async()=>{
  let count=0
  const invalid=[
    request('/account'),request('//example.org'),request('/movie/550/../account'),
    request('/find/tt1234567'),request('/movie/0'),request('/watch/providers/person'),
    request('/discover/movie',{with_networks:'213'}),request('/discover/tv',{page:'501'}),
    request('/discover/tv',{page:'-1'}),request('/discover/movie',{with_watch_providers:'1899'}),
    request('/discover/tv',{with_watch_providers:'1899|x',watch_region:'GB'}),
    request('/discover/tv',{'first_air_date.gte':'2023-02-29'}),request('/search/movie',{query:' '}),
    request('/discover/tv',{with_networks:'1&api_key=two'}),request('/discover/tv',{with_original_language:'english'}),
    request('/movie/1',{append_to_response:'account_states'}),request('/movie/1',{api_key:'bad'}),
    request('/movie/1',{constructor:'bad'}),request('/movie/1',{},'POST'),
    new Request('https://example.org/api/tmdb?path=/movie/1&path=/movie/2'),
    new Request('https://example.org/api/tmdb?path=/discover/tv&page=1&page=2')
  ]
  for(const input of invalid) {
    const res=await serve(input,token,async()=>{count++;return Response.json({})})
    assert.equal(res.status,input.method==='POST'?405:400,input.url)
    assert.equal(res.headers.get('cache-control'),'no-store')
  }
  assert.equal(count,0)
})

test('redacts failures, honors rate limits and rejects invalid success responses',async()=>{
  for (const [status,body,expected] of [[401,token,503],[403,token,503],[404,'',404],[500,token,502],[429,'',429],
                                         [200,'[]',502],[200,'not JSON',502],[200,'{"success":false}',502]]) {
    const output=await serve(request('/movie/550'),token,async()=>new Response(body,{status,headers:{'retry-after':'8'}}))
    assert.equal(output.status,expected)
    assert.equal(output.headers.get('retry-after'),status===429?'8':null)
    assert.equal(output.headers.get('cache-control'),'no-store')
    assert.ok(!(await output.text()).includes(token))
  }
  const output=await serve(request('/movie/550'),token,async()=>{throw new Error(token)})
  assert.equal(output.status,502)
  assert.ok(!(await output.text()).includes(token))
})
