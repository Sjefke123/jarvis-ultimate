import { CATEGORIES } from './types.ts';

export const API = `De skill draait in een zandbak. Alleen dit bestaat (geen require, import, fetch, process of window):
actions.naam = async function (args, jarvis) { return { ..., tekst: "korte zin voor de gebruiker" }; };
jarvis.http.get(url, {headers}) / .post(url, json, {headers}) / .request(url, {method, headers, body}) -> {status, ok, text, json()}   permissie net.fetch (internet) of net.local (eigen netwerk); elke host moet in "hosts" staan
jarvis.files.read(pad) -> tekst | write(pad, tekst) | list(map) -> [{name,type,size,modified}] | exists(pad) | search({root,name,content,minMb,limit}) -> [{path,size}]   permissies fs.read / fs.write
jarvis.shell.run(opdracht) -> {code, stdout, stderr}   shell.read of shell.exec
jarvis.server.status(naam) | .logs(naam,{unit,errors,lines}) | .run(naam, opdracht)   server.read / server.exec
jarvis.system.status() system.info | jarvis.ai.ask(vraag,{system,json}) ai.use | jarvis.memory.search(q)/save(tekst) memory.read/memory.write | jarvis.notify(titel, tekst) notify
jarvis.store.get(sleutel, standaard)/set/delete/keys (eigen opslag, geen permissie nodig) | jarvis.settings.naam | jarvis.now() | jarvis.sleep(ms) | jarvis.skill(id, actie, args) skill.run
Geheimen: zet "{{secret:naam}}" in een header; de waarde is voor de code onzichtbaar.
Gooi bij problemen new Error("duidelijke Nederlandse uitleg").`;
export const MANIFEST = `{"id":"korte-naam","name":"Leesbare naam","description":"wat de skill doet","category":"${CATEGORIES.join('|')}","version":"1.0.0","icon":"puzzle","permissions":[],"hosts":[],"secrets":[{"name":"sleutel","label":"API-sleutel","hosts":["api.x.nl"]}],"settings":[{"name":"x","label":"X","type":"string","default":""}],"actions":{"naam":{"description":"wat de actie doet","params":{"p":{"type":"string|number|integer|boolean|array|object","description":"uitleg"}},"required":["p"],"readonly":true,"triggers":["zin met {p}"]}}}`;
export const TESTS = `[{"name":"wat wordt getest","action":"naam","args":{},"mocks":{"http":[{"match":"deel van de url","status":200,"json":{}}],"files":{"pad":"inhoud"},"shell":[{"match":"deel van opdracht","stdout":"","code":0}],"server":[{"match":"","stdout":""}],"serverStatus":{},"ai":"antwoord","store":{},"memory":[]},"expect":{"path":{"veld.0.naam":"waarde"},"contains":["tekst"],"error":"deel van de foutmelding"}}]`;

/** On the phone there is no terminal and no free access to files; phone functions are available instead. */
export const PHONE_PERMISSIONS = ['net.fetch', 'net.local', 'ai.use', 'memory.read', 'memory.write', 'notify', 'system.info', 'skill.run', 'phone.control', 'phone.private'];
export const API_PHONE = API.split('\n').filter((l) => !/^jarvis\.(files|shell|server)/.test(l)).join('\n') + `
jarvis.tool(naam, {argumenten}) bedient de telefoon en geeft het resultaat terug. Namen en argumenten staan in de lijst met telefoonfuncties; gebruik geen andere.`;
