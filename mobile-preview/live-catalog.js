"use strict";
const MoonCatLive=(()=>{
 const languages={hi:"Hindi",en:"English"};
 const definitions=Object.entries(languages).flatMap(([language,label])=>["movie","series"].flatMap(type=>["popular","new","upcoming"].map(mode=>({id:language+"-"+type+"-"+mode,label:mode[0].toUpperCase()+mode.slice(1)+" "+label+" "+(type==="movie"?"Movies":"Series"),type,kind:"live",language,mode}))));
 const date=()=>new Date().toISOString().slice(0,10),cache=new Map(),groups=new Map();
 let seedData={},queue=Promise.resolve(),retryAfter=0;
 function seed(data){seedData=data||{};}
 function request(u){const job=queue.then(async()=>{if(Date.now()<retryAfter)throw Error("Metadata service temporarily rate limited");try{return await MoonCat.providerJson(u,3600000);}catch(e){if(/429|rate limit/i.test(e.message))retryAfter=Date.now()+300000;throw e;}});queue=job.catch(()=>{});return job;}
 const url=(host,params)=>"https://"+host+"/w/api.php?"+new URLSearchParams({...params,format:"json"}).toString();
 const claim=(e,p)=>(e?.claims?.[p]||[]).filter(c=>c.rank!=="deprecated").map(c=>c.mainsnak?.datavalue?.value).filter(Boolean);
 function categories(d,y=new Date().getFullYear()){
 const l=languages[d.language];
 if(d.type==="movie")return [y+" "+l+"-language films",(y+1)+" "+l+"-language films",(y-1)+" "+l+"-language films"];
 return d.language==="hi"?[y+" Indian television series debuts",(y+1)+" Indian television series debuts","Hindi-language television shows",(y-1)+" Indian television series debuts"]:[y+" American television series debuts",y+" British television series debuts",(y+1)+" American television series debuts",(y+1)+" British television series debuts",(y-1)+" American television series debuts"];
 }
 function categoryQuery(c,cursor={}){return url("en.wikipedia.org",{action:"query",generator:"categorymembers",gcmtitle:"Category:"+c,gcmnamespace:0,gcmlimit:50,prop:"pageprops|pageviews",pvipdays:30,formatversion:2,...cursor});}
 function entityQuery(ids){return url("www.wikidata.org",{action:"wbgetentities",ids:ids.join("|"),props:"claims|labels",languages:"en"});}
 function normalize(d,e,p,c){
 const id=claim(e,"P345").find(x=>/^tt\d+$/.test(x));if(!id)return null;
 const lang=d.language==="hi"?"Q1568":"Q1860",langs=[...claim(e,"P364"),...claim(e,"P407")].map(x=>x.id);
 if(langs.length&&!langs.includes(lang))return null;
 if(!c.includes(languages[d.language]+"-language")&&!langs.includes(lang))return null;
 const dates=[...claim(e,d.type==="movie"?"P577":"P580"),...(d.type==="series"?claim(e,"P577"):[])].filter(v=>v.precision>=11&&/^\+\d{4}-\d{2}-\d{2}/.test(v.time||"")).map(v=>v.time.slice(1,11)).sort();
 const released=dates[0]||"";
 return {id,type:d.type,name:e.labels?.en?.value||p.title,poster:"https://images.metahub.space/poster/medium/"+id+"/img",background:"https://images.metahub.space/background/medium/"+id+"/img",released,year:released.slice(0,4),description:"",genres:[],videos:[],originalLanguage:d.language,views:Object.values(p.pageviews||{}).reduce((n,v)=>n+(Number(v)||0),0)};
 }
 function select(d,items,today=date()){
 const seen=new Set(),a=items.filter(x=>x&&x.released&&!seen.has(x.id)&&seen.add(x.id)&&(d.mode==="upcoming"?x.released>today:x.released<=today));
 return a.sort((x,y)=>d.mode==="upcoming"?x.released.localeCompare(y.released):d.mode==="new"?y.released.localeCompare(x.released):y.views-x.views);
 }
 async function readCategory(d,c){
 let cursor={},rows=[];
 for(let page=0;page<1;page++){
 const raw=await request(categoryQuery(c,cursor));
 const pages=(raw.query?.pages||[]).filter(p=>/^Q\d+$/.test(p.pageprops?.wikibase_item||""));
 const ids=[...new Set(pages.map(p=>p.pageprops.wikibase_item))];
 if(ids.length){const data=await request(entityQuery(ids));for(const p of pages){const x=normalize(d,data.entities?.[p.pageprops.wikibase_item],p,c);if(x)rows.push(x);}}
 if(!raw.continue)break;cursor=raw.continue;
 }return rows;
 }
 function group(d){
 const k=d.language+":"+d.type,h=groups.get(k);if(h&&h.until>Date.now())return h.work;
 const work=(async()=>{const rows=[],cats=categories(d);let i=0;async function worker(){while(i<cats.length){const c=cats[i++];try{rows.push(...await readCategory(d,c));}catch{}}}await Promise.all([worker(),worker()]);return rows;})();
 groups.set(k,{until:Date.now()+3600000,work});return work;
 }
 function stored(d){try{return JSON.parse(localStorage.getItem("mooncat-live12:"+d.id)||"null")?.items||seedData[d.id]||[];}catch{return seedData[d.id]||[];}}
 async function load(d,page=1){
 const hit=cache.get(d.id);let items=hit&&hit.until>Date.now()?hit.items:null;
 let stale=false;if(!items){items=select(d,await group(d));if(items.length){cache.set(d.id,{until:Date.now()+3600000,items});try{localStorage.setItem("mooncat-live12:"+d.id,JSON.stringify({items,at:Date.now()}));}catch{}}else {items=select(d,stored(d));stale=true;}}
 return {items:items.slice((page-1)*20,page*20),more:page*20<items.length,stale};
 }
 // Browse successive public metadata category pages on demand, not a fixed starter list.
 function browser(d){
  let year=new Date().getFullYear(),index=0,cursor={},category="",done=false;
  let cats=d.type==="series"&&d.language==="hi"?["Hindi-language television shows"]:[];
  function nextCategory(){
   while(!cats.length){
    if(year<1900){done=true;return "";}
    cats=d.type==="movie"?[year+" "+languages[d.language]+"-language films"]:
       d.language==="hi"?[year+" Indian television series debuts"]:[year+" American television series debuts",year+" British television series debuts"];
    year--;
   }
   return cats.shift();
  }
  return async function next(){
   if(done)return {items:[],more:false};
   if(!category){category=nextCategory();if(done)return {items:[],more:false};}
   const raw=await request(categoryQuery(category,cursor));
   const pages=(raw.query?.pages||[]).filter(p=>/^Q\d+$/.test(p.pageprops?.wikibase_item||""));
   const ids=[...new Set(pages.map(p=>p.pageprops.wikibase_item))],entities={};
   for(let i=0;i<ids.length;i+=25){const data=await request(entityQuery(ids.slice(i,i+25)));Object.assign(entities,data.entities||{});}
   const items=select(d,pages.map(p=>normalize(d,entities[p.pageprops.wikibase_item],p,category)).filter(Boolean));
   if(raw.continue)cursor=raw.continue;else{cursor={};category="";}
   return {items,more:!done};
  };
 }
 return {clearCache(){cache.clear();groups.clear();},definitions,categories,categoryQuery,entityQuery,normalize,select,load,stored,seed,browser,configured:()=>true,resolve:async item=>item};
})();
if(typeof module!=="undefined")module.exports=MoonCatLive;
else MoonCatCatalog.definitions.push(...MoonCatLive.definitions);
