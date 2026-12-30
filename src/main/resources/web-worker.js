// Keeps the last working copy of the page, for when the server is off or restarting.
const STORE='quietrestart-1',PAGES=['/','/logo.png'];
self.addEventListener('install',e=>e.waitUntil(caches.open(STORE).then(c=>c.addAll(PAGES)).then(()=>self.skipWaiting())));
self.addEventListener('activate',e=>e.waitUntil(self.clients.claim()));
self.addEventListener('fetch',e=>{
  const url=new URL(e.request.url);
  if(e.request.method!=='GET'||url.origin!==location.origin||!PAGES.includes(url.pathname))return;
  e.respondWith((async()=>{
    const store=await caches.open(STORE);
    try{
      const answer=await fetch(e.request);
      if(answer.ok)await store.put(url.pathname,answer.clone());
      if(answer.status<500)return answer; // above that, a proxy is speaking for a server that is off
    }catch(error){/* nobody answered */}
    return (await store.match(url.pathname))||Response.error();
  })());
});
