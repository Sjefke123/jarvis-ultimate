# JARVIS API

Eén API voor dashboard, desktop en Android. Basis: `http(s)://<adres>:7700`. JSON in en uit.

- Aanmelden: header `Authorization: Bearer <token>`. Fouten: HTTP-status met `{"error":"tekst voor de gebruiker","code":"..."}`.
- Tijden zijn milliseconden sinds 1970. Zonder aanduiding is het antwoord `{"ok":true}`.
- Onversleuteld HTTP werkt alleen op de computer zelf en via Tailscale; anders HTTPS met het eigen certificaat. Clients controleren de SHA-256-vingerafdruk (`fp`, 64 hextekens van het DER-certificaat) uit de koppelcode.

## Aanmelden (openbaar)
| Route | In | Uit |
|---|---|---|
| GET /api/hello | | `{app:"jarvis",name,version,hasOwner,os,host,fingerprint}`; `setupCode` nodig als niet lokaal |
| POST /api/setup | `{name,password,code?}` | `{token,name}` (alleen eerste keer) |
| POST /api/login | `{password,device}` | `{token,name}` |
| POST /api/local-login | header `x-jarvis-local: <JARVIS_LOCAL_TOKEN>` | `{token,name}` of 409 als er nog geen eigenaar is |
| POST /api/pair/finish | `{code,device,platform}` | `{token,name,deviceId}` |
| POST /hook/:token | json | start een automatisering |

## Algemeen
| Route | In | Uit |
|---|---|---|
| POST /api/logout | | |
| GET /api/sessions · DELETE /api/sessions/:id | | `[{id,device,platform,ip,created_at,last_seen,current}]` |
| POST /api/password | `{old,next}` | |
| POST /api/pair/start | | `{code,expires,urls:[..],fingerprint,link,qr}`; `qr` is een SVG-tekst, `link` = `jarvis://pair?url=&code=&fp=` |
| GET /api/status | | `{version,uptime,host,os,ai:{online,local,mode,current,problem?},system:{cpu,ram,ramTotalMb,ramUsedMb,disk,diskFreeMb,battery?,gpu?},tasks,approvals,unread,level,servers:{total,offline},voice,jarvisRamMb}` |
| GET /api/settings · PATCH /api/settings | `{groep:{sleutel:waarde}}` | alle instellingen (zie core/src/config.ts DEFAULTS) |
| GET /api/notifications · POST /api/notifications/read | `{id?}` | `[{id,ts,title,body,level,data,read}]` |
| GET /api/search?q= | | `[{type,id,title,text,at}]` |
| GET /api/logs?level=&q=&limit= | | `[{ts,level,scope,msg}]` |
| GET /api/audit?q=&before=&limit= | | `{rows:[{seq,ts,actor,action,target,result,detail}],verify:{ok,rows,brokenAt?}}` |
| GET /api/stats?days=30 | | `{days:[{day,calls,tokens_in,tokens_out,local,errors,cached,avg_ms}],models:[{provider,model,calls,ok,avg_ms,tps,local}],tools:[{name,n,errors}],chats,memories,skills,tasks,skillRuns}` |

## Gesprek
| Route | In | Uit |
|---|---|---|
| POST /api/chat | `{text,convId?,images?:[dataurl],agent?,model?,provider?,prefer?,projectId?,voice?}` | SSE, zie onder |
| POST /api/chat/stop | `{convId}` | |
| GET /api/chats?q=&archived=1 | | `[{id,title,created_at,updated_at,preview,archived,project_id,origin}]` |
| GET /api/chats/:id | | `{...gesprek,messages:[{id,role,content,created_at,rating,meta}]}` |
| PATCH /api/chats/:id · DELETE | `{title?,archived?,projectId?}` | |
| POST /api/feedback | `{messageId,rating:1\|-1\|0,note?}` | |

SSE-gebeurtenissen (`event:` + `data:` json): `run.start {convId,messageId,runId}`, `route {provider,providerName,model,local,via?,reason?}`, `thinking {text}`, `delta {text}`, `reset {}` (wis de tekst tot nu toe), `tool.start {id,name,title,agent}`, `tool.end {id,name,title,ok,ms,output,agent}`, `agent {agent,state}`, `approval {id,...}`, `approval.done {id,status}`, `evaluate {...}`, `final {convId,messageId,text,ok,meta}`, `error {message}`. `meta`: `{agent,providerName,model,local,quick?,ms,tokens?,steps:[{name,title,ok,ms,output}],evaluation?}`.

## Goedkeuringen en beveiliging
| Route | In | Uit |
|---|---|---|
| GET /api/approvals | | `{pending:[{id,permission,title,detail,actor,created_at,risk}],history:[...]}` |
| POST /api/approvals/:id | `{approve:bool,scope:"once"\|"run"\|"always"}` | |
| GET /api/control · PUT /api/control | `{area:"*"\|"apps"\|…,level:"off"\|"ask"\|"on"}` | `{areas:[{id,icon,nl,en,nlInfo,enInfo,level,canOn}]}` |
| GET /api/permissions · PUT /api/permissions | `{actor,permission,effect:"allow"\|"ask"\|"deny"\|null}` | `{defs:[{id,nl,en,risk}],policies:[{actor,permission,effect}]}` |
| GET /api/security | | `{score,items:[{id,name,ok,text,fix?}]}` |
| GET /api/secrets · DELETE /api/secrets/:name | | `[{name,note,updated_at}]` (nooit waarden) |

## AI en modellen
| Route | In | Uit |
|---|---|---|
| GET /api/ai/presets | | bekende aanbieders `[{id,name,type,url,keyUrl?,note?,local?}]` |
| GET /api/ai/providers · POST · DELETE /:id · POST /:id/test | `{id?,type,name,url,key?,enabled,priority}` | `[{id,type,name,url,enabled,priority,hasKey,local,status}]`; test: `{ok,text,ms,models}` |
| POST /api/ai/detect | | gevonden FreeLLMAPI/Ollama/LM Studio/llama.cpp |
| GET /api/ai/models | | `[{provider,providerName,id,name,local,ready,caps:{chat,tools,vision,code,reasoning,embedding},quality,speed,ctx,params}]` |
| GET /api/ai/bots | | `[{id,nl,en,desc,icon,config:{prefer,provider,model},pick:{provider,providerName,model,local,reason}\|null}]` |
| PUT /api/ai/bots/:id | `{prefer,provider,model}` | |
| GET /api/ai/hardware | | hardwareprofiel |
| GET /api/ai/local | | `{engine:{installed,version,available},models:[{id,name,size,running,catalogId,tps?}],downloads:[{ref,done,total,status,error?}],catalog:[{id,name,size,ramMb,params,good:[..],fits,estTps,recommended,installed}]}` (snelste bovenaan) |
| POST /api/ai/local/engine · /pull `{ref}` · /cancel `{ref}` · /stop `{id}` · /benchmark `{id}` · DELETE /api/ai/local/:id | | benchmark: `{tps,promptTps,ms}` |

## Geheugen en leren
| Route | In | Uit |
|---|---|---|
| GET /api/memories?q=&kind=&status= · POST · PATCH /:id · DELETE /:id | `{text,kind,tags?,pinned?,projectId?}` | `[{id,kind,text,tags,importance,pinned,status,created_at,updated_at,used_at,uses,score?}]` |
| GET /api/memories/:id/history | | |
| GET /api/learning | | `{suggestions,errors,workflows,commands,evaluations,stats}` |
| POST /api/learning/suggestions/:id | `{accept:bool}` | |
| DELETE /api/learning/:soort/:id | soort = errors, workflows, commands | |

## Skills
| Route | In | Uit |
|---|---|---|
| GET /api/skills | | `[{id,name,description,category,version,icon,enabled,source,permissions,health,stats,actions,secrets,settings}]` |
| GET /api/skills/:id · DELETE | | detail met `code,docs,tests,versions,manifest` |
| POST /api/skills/:id/enabled `{on}` · /test · /run `{action,args}` · /rollback `{version}` · /config `{settings,secrets}` | | |
| GET /api/skills/:id/export | | bundel (json) |
| POST /api/skills/inspect `{bundle}` · /install `{bundle,hash}` | | `{check:{hash,problems,conflicts,scan},manifest,code,test}` |
| POST /api/factory | `{request,improve?,combine?}` | `{task}` |
| GET /api/factory/drafts · POST /api/factory/drafts/:id `{hash}` · DELETE | | |
| POST /api/factory/audit | | controle van alle skills |
| GET /api/market · GET /api/market/:id?source= · POST /api/market/:id/install | `{source,hash}` | `{items:[...],errors}`; detail: `{item,check,manifest,docs,code,test}` |

## Agents, taken, automatisering
| Route | In | Uit |
|---|---|---|
| GET /api/agents | | `[{id,nl,en,desc,icon,tools:[..],active,runs,okRate,lastRun}]` |
| POST /api/agents/:id/run | `{goal}` | `{task}` |
| GET /api/tasks · POST /api/tasks/:id/cancel · POST /api/tasks/clear | | `[{id,title,kind,agent,status,progress,step,log:[{ts,text}],result,error,created_at,ended_at}]` |
| GET /api/automations · POST · DELETE /:id · POST /:id/enabled `{on}` · POST /:id/run · GET /:id/runs | `{id?,name,description,trigger,conditions,actions,grants}` | |
| GET /api/automations/meta | | `{events:{naam:uitleg},recipes:[...],tools:[{name,nl,params,required}]}` |

`trigger`: `{type:"cron",cron}`, `{type:"when",text:"elke dag om 8 uur"}`, `{type:"event",event,filter?}`, `{type:"folder",path,pattern?}`, `{type:"phrase",phrases:[]}`, `{type:"webhook"}`, `{type:"manual"}`.

## Computer, servers, koppelingen, projecten
| Route | In | Uit |
|---|---|---|
| GET /api/tools · POST /api/tools/:name `{args}` | | lijst `[{name,group,nl,en,desc,params,required,readonly}]`; uitvoeren: `{ok,value\|error}` |
| GET /api/devices · POST /api/devices/:id/call `{tool,args}` · DELETE /api/devices/:id | | `[{id,name,platform,online,tools:[{name,desc,params}],info,last_seen}]` |
| GET /api/servers · POST · DELETE /:id · POST /api/servers/probe `{host,port}` | `{id?,name,host,port,user,auth:"key"\|"password"\|"agent",password?,privateKey?,sudoPassword?,fingerprint,enabled}` | |
| GET /api/servers/:id | | `{...server,status,metrics:[{ts,cpu,ram,disk,load}],alerts}` |
| GET /api/servers/:id/services · /containers · /logs?unit=&lines=&errors= · /network · /backups · /updates | | |
| POST /api/servers/:id/action | `{kind:"service"\|"container",name,action:"start"\|"stop"\|"restart"}` | |
| GET /api/plugins/types · GET /api/plugins · POST · DELETE /:id · POST /:id/enabled `{on}` · POST /:id/test | `{id?,type,name,config,key?}` | |
| GET /api/projects · POST `{request,name?}` · GET /:id · POST /:id/check · DELETE /:id · GET /:id/files · GET /:id/file?path= | | |

## Spraak
| Route | In | Uit |
|---|---|---|
| GET /api/voice | | `{offline:{engine,stt,tts,wake},packs:[{id,name,kind,lang,size,installed}],voices:[{id,name,lang,offline}],online:{stt,tts}}` |
| POST /api/voice/packs/:id · DELETE | | `{task}` |
| POST /api/voice/transcribe?lang= | WAV | `{text,lang,provider,offline}` |
| POST /api/voice/speak | `{text,voice?,speed?,lang?}` | WAV/MP3; kop `x-voice-provider` |

WebSocket `/ws/voice?token=`: client stuurt binaire PCM16 mono 16 kHz en JSON `{type:"start",mode:"ptt"|"handsfree"|"wake",convId?}`, `{type:"end"}`, `{type:"stop"}` (onderbreken), `{type:"said"}` (afspelen klaar). Server stuurt `{type:"state",state:"idle"|"wake"|"listening"|"thinking"|"speaking"}`, `{type:"wake"}`, `{type:"heard",text,lang}`, `{type:"delta",text}`, `{type:"say",text,last,seq}` gevolgd door één binair bericht met WAV/MP3 (of `{type:"say",...,browser:true}` zonder audio: gebruik de stem van het apparaat), `{type:"final",text,convId}`, `{type:"interrupt"}`, `{type:"error",message}`.

## Niveaus en onderhoud
| Route | In | Uit |
|---|---|---|
| GET /api/levels · POST /api/levels/check | | `{level,levels:[{n,name,unlocked,checks:[{id,name,ok,evidence,ts}]}]}` |
| GET /api/maintenance | | `{health:{ts,items:[{id,name,level,ok,text,fix}]},backups:[{id,ts,size,kind}],update,managed}` |
| POST /api/maintenance/health · /backup · /restore `{id}` · /export `{password}` (bestand) · /import?password= (bestand) · /check-update · /update · /rollback · /restart | | |

## Synchroniseren (telefoon)
`POST /api/sync` in `{since,memories:[{id,kind,text,tags,updated_at,deleted?}],chats:[{id,title,created_at,messages:[{id,role,content,created_at,meta?}]}]}` uit `{now,memories:[...],chats:[...],settings:{general,voice,ui},skills:[{id,name,description,icon,enabled}],bots:{...}}`. Laatste wijziging wint; niets wordt gewist zonder `deleted`.

## WebSocket /ws
Eerste bericht: `{type:"hello",token,device:{name,platform,info?,tools:[{name,desc,params:{naam:{type,description}}}]}?}`; antwoord `{type:"ready"}`. Daarna `{type:"event",name,data}`: `settings.changed, approval.request, approval.done, notification, server.status, server.alert, task.update, skills.changed, models.changed, chat.changed, chat.message, automation.done, plugins.changed, device.online, device.offline, voice.stop, status`. Voor bestuurbare apparaten: server stuurt `{type:"device.call",id,tool,args}`, client antwoordt `{type:"device.result",id,ok,data|error}`; `{type:"device.info",info}` werkt gegevens zoals batterij bij. Elke 25 s ping.

## Aanvullingen
- Automatisering `conditions`: `[{left,op,right}]` met `op` = `= != > < bevat "bevat niet" bestaat tussen`; `left` is een pad zoals `rapport.cpu`. `actions`: `{type:"tool",tool,args}`, `{type:"prompt",prompt,agent?}`, `{type:"notify",title,text,level?,ring?}`, `{type:"delay",seconds}`, `{type:"if",if:{left,op,right},then:[],else:[]}`, `{type:"http",url,method,body}`; elke actie kan `save:"naam"` en `continueOnError:true` hebben. Waarden invullen met `{{naam}}`. `grants` = permissies die deze automatisering zonder vragen mag gebruiken; `POST /api/automations/needs {actions}` geeft `[{permission,label,grantable}]`. Uitvoer bevat `describe`, `next_run`, `last_run`, `last_status` en bij een webhook `hook` (pad). Trigger `cron` bevat ook `text` (leesbaar).
- Servers: eerst `POST /api/servers/probe` → `{fingerprint}`, toon die en stuur hem mee als `fingerprint`. Eigen sleutel maken: `POST /api/servers/key {name}` → `{ref,publicKey,command}`; daarna opslaan met `keyRef:ref`. `POST /api/servers/:id/refresh` meet direct.
- Leren: `POST /api/learning/suggestions/:id` geeft `{ok}`, `{task}` of `{text}`. `POST /api/learning/workflows/:id/enabled {on}`.
- Bestanden terugzetten: `GET /api/files/undo`, `POST /api/files/undo/:id`.
- Skill uitvoeren geeft `{ok,value,error,logs,ms}`. `POST /api/maintenance/import`: wachtwoord in kop `x-backup-password` (URI-gecodeerd).
- `POST /api/ai/local/benchmark {id,provider?}` → `{tps,ttft,ms}`. Statusantwoord bevat ook `agents` (actieve agents met `goal`, `step`).
- `/ws/voice` stuurt ook `{type:"reset"}`, `approval`, `tool.start`; `say` met `empty:true` heeft geen audio en sluit het antwoord af.
