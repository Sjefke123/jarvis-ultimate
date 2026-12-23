package nl.jarvis.app.device

/** Runs inside a web page. What is typed in a password or code field is never read back. */
internal object BrowserJs {
    private const val BASE = """
const all=function(r,s,o){o=o||[];const w=document.createTreeWalker(r,1);let e=w.currentNode;while(e){if(e.matches&&e.matches(s))o.push(e);if(e.shadowRoot)all(e.shadowRoot,s,o);if(e.tagName==='IFRAME'){try{if(e.contentDocument&&e.contentDocument.body)all(e.contentDocument.body,s,o)}catch(x){}}e=w.nextNode()}return o};
const vis=function(e){const r=e.getBoundingClientRect();if(r.width<2||r.height<2)return false;const c=getComputedStyle(e);return c.visibility!=='hidden'&&c.display!=='none'&&!e.disabled};
const lab=function(e){let t=e.getAttribute('aria-label')||'';if(!t&&e.tagName==='INPUT'&&/^(submit|button)/.test(e.type))t=e.value;if(!t&&e.tagName!=='INPUT'&&e.tagName!=='TEXTAREA'&&!e.isContentEditable)t=e.innerText||'';if(!t&&e.labels&&e.labels[0])t=e.labels[0].innerText;if(!t)t=e.placeholder||e.title||e.name||e.id||'';return t.replace(/\s+/g,' ').trim().slice(0,80)};
const set=function(e,v){e.focus();if(e.isContentEditable){document.execCommand('insertText',false,v);return}const p=e.tagName==='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;Object.getOwnPropertyDescriptor(p,'value').set.call(e,v);e.dispatchEvent(new Event('input',{bubbles:true}));e.dispatchEvent(new Event('change',{bubbles:true}))};
const inputs=function(){return all(document.body,'input').filter(vis)};
const names=function(e){return [e.name,e.id,e.placeholder,e.autocomplete,e.getAttribute('aria-label')||'',e.labels&&e.labels[0]?e.labels[0].innerText:''].join(' ')};
const isCode=function(e){const n=names(e);return e.type!=='password'&&/^(text|tel|number|)${'$'}/.test(e.type)&&(/one-time-code/.test(e.autocomplete)||/otp|2fa|mfa|totp|verif|(^|[^a-z])code([^a-z]|${'$'})/i.test(n))&&!/post|zip|country|land|promo|coupon|korting|area/i.test(n)};
const isUser=function(e){return e.type!=='password'&&/^(text|email|tel|)${'$'}/.test(e.type)&&!isCode(e)&&(e.type==='email'||/user|login|e-?mail|identifier|account|gebruiker/i.test(names(e)))&&!/search|zoek/i.test(names(e))};
const press=function(){return all(document.body,'button,input[type=submit],input[type=button],[role=button]').filter(vis)};
const isSend=function(e){return /^(send|verzenden|versturen|verstuur|verzend|stuur)( now| nu)?([^a-z]|${'$'})/i.test(lab(e))&&!/feedback|link|code/i.test(lab(e))};
const flat=function(s){return (s||'').toLowerCase().replace(/\s+/g,' ').trim()};
const text=function(){let s=document.body.innerText;all(document.body,'input,textarea').forEach(function(e){if(e.type!=='password'&&!isCode(e))s+=' '+e.value});all(document.body,'iframe').forEach(function(f){try{s+=' '+f.contentDocument.body.innerText}catch(x){}});return flat(s)};
const holds=function(to,body){const t=text();return to.every(function(x){return t.indexOf(flat(x))>=0})&&t.indexOf(flat(body).slice(0,80))>=0};
"""
    private fun wrap(s: String) = "(function(){try{if(!document.body)return '{}';$BASE$s}catch(e){return JSON.stringify({error:String(e).slice(0,200)})}})()"
    /** What kind of page is this? [to] and [body] are JSON. */
    fun state(to: String, body: String) = wrap("""
const i=inputs();const pw=i.filter(function(e){return e.type==='password'});const send=press().filter(isSend);
const login=pw.length>0||/log.?in|sign.?in|auth|identifier|aanmeld/i.test(location.host+location.pathname+' '+document.title);
const t=document.body.innerText.slice(0,20000);
return JSON.stringify({host:location.hostname,url:location.href,ready:document.readyState==='complete',pw:pw.length===1&&pw[0].autocomplete!=='new-password',fresh:pw.length>1||pw.some(function(e){return e.autocomplete==='new-password'}),code:i.some(isCode),user:login&&!send.length&&i.some(isUser),send:send.length>0,holds:$to.length>0&&holds($to,$body),
said:(t.match(/[^\n]{0,40}(bericht|message|e-?mail|mail)[^\n]{0,25}(verzonden|verstuurd|sent)[^\n]{0,40}/i)||[''])[0].trim()})""")
    /** Fills the account and, when it is on the page, the password; then goes on. Nothing happens on another site than [host]. */
    fun fill(host: String, user: String, pass: String) = wrap("""
if(location.hostname!==$host)return JSON.stringify({did:'other'});
const i=inputs();const p=i.filter(function(e){return e.type==='password'})[0];const u=i.filter(isUser)[0];
if(u&&$user)set(u,$user);if(p)set(p,$pass);if(!p&&!u)return JSON.stringify({did:'none'});
const f=(p||u).form;const go=(f?all(f,'button,input[type=submit]'):press()).filter(vis).filter(function(e){return e.type==='submit'&&f||/^(next|volgende|log ?in|inloggen|sign ?in|aanmelden|doorgaan|continue|verder)/i.test(lab(e))});
const b=go.filter(function(e){return !/google|apple|facebook|passkey|sso/i.test(lab(e))})[0];
setTimeout(function(){if(b)b.click();else if(f)f.requestSubmit()},250);
return JSON.stringify({did:p?'password':'user'})""")
    fun code(host: String, v: String) = wrap("""
if(location.hostname!==$host)return JSON.stringify({did:'other'});
const c=inputs().filter(isCode);if(!c.length)return JSON.stringify({did:'none'});
if(c.length>=$v.length&&c[0].maxLength===1)$v.split('').forEach(function(x,n){set(c[n],x)});else set(c[0],$v);
const f=c[0].form;const b=(f?all(f,'button,input[type=submit]'):press()).filter(vis).filter(function(e){return /^(verify|controleer|verifi|bevestig|confirm|next|volgende|log ?in|inloggen|sign ?in|doorgaan|continue|verder)/i.test(lab(e))||f&&e.type==='submit'})[0];
setTimeout(function(){if(b)b.click()},250);return JSON.stringify({did:'code'})""")
    /** A tap by the user: the site's own way for someone who does not know the password. */
    fun way(forgot: Boolean) = wrap("""
const r=${if (forgot) "/forgot|vergeten|reset|trouble|can.?t access|problemen/i" else "/another way|andere manier|other way|send.{0,12}code|code.{0,20}(send|stuur|sms|text|phone|telefoon|mail)|(sms|sms.?code)|get a code|use a code|met (een )?code|sign.in options|inlogopties/i"};
const b=all(document.body,'a,button,[role=button],[role=link]').filter(vis).filter(function(e){return r.test(lab(e))})[0];if(!b)return JSON.stringify({did:'none'});b.click();return JSON.stringify({did:lab(b)})""")
    /** Presses send only when exactly this receiver and this text are still on this page. */
    fun send(host: String, to: String, body: String) = wrap("""
if(location.hostname!==$host)return JSON.stringify({did:'other'});if(!holds($to,$body))return JSON.stringify({did:'changed'});
const b=press().filter(isSend)[0];if(!b)return JSON.stringify({did:'none'});b.click();return JSON.stringify({did:'sent'})""")

    // ---- for the AI --------------------------------------------------------------------------------------------------------
    fun read() = wrap("""
const l=all(document.body,'a[href],button,input,textarea,select,[role=button],[role=link],[contenteditable=true]').filter(vis).filter(function(e){return e.type!=='hidden'&&lab(e)}).slice(0,70);window.__jv=l;
const k=function(e){if(e.tagName==='A'||e.getAttribute('role')==='link')return 'link';if(e.type==='password'||isCode(e))return 'geheim';if(e.tagName==='SELECT')return 'keuze';if(e.tagName==='TEXTAREA'||e.isContentEditable||e.tagName==='INPUT'&&!/^(submit|button|checkbox|radio|image|file)/.test(e.type))return 'veld';return 'knop'};
window.__jk=k;return JSON.stringify({title:document.title,url:location.href,text:document.body.innerText.replace(/\n{3,}/g,'\n\n').slice(0,3500),items:l.map(function(e,n){return '['+(n+1)+'] '+k(e)+' "'+lab(e)+'"'}).join('\n')})""")
    fun about(n: Int) = wrap("const e=(window.__jv||[])[$n-1];if(!e||!e.isConnected)return '{}';return JSON.stringify({kind:window.__jk(e),label:lab(e),href:e.href||''})")
    fun click(n: Int, label: String, host: String) = wrap("const e=(window.__jv||[])[$n-1];if(!e||!e.isConnected||lab(e)!==$label||location.hostname!==$host)return JSON.stringify({did:'changed'});e.scrollIntoView({block:'center'});e.click();return JSON.stringify({did:'click'})")
    fun type(n: Int, label: String, v: String, host: String) = wrap("const e=(window.__jv||[])[$n-1];if(!e||!e.isConnected||lab(e)!==$label||location.hostname!==$host||window.__jk(e)!=='veld')return JSON.stringify({did:'changed'});set(e,$v);return JSON.stringify({did:'type'})")
}
