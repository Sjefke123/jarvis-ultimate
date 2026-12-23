/** Small typed event bus. Everything that other parts, clients or automations may react to goes through here. */
export interface BusEvent { name: string; data: any; ts: number }
type Handler = (e: BusEvent) => void;

export class Bus {
  private handlers = new Map<string, Set<Handler>>();

  /** `name` is an exact event name, a prefix such as `server.*`, or `*`. Returns an unsubscribe function. */
  on(name: string, fn: Handler): () => void {
    let set = this.handlers.get(name);
    if (!set) this.handlers.set(name, (set = new Set()));
    set.add(fn);
    return () => { set.delete(fn); };
  }

  emit(name: string, data: any = {}): void {
    const e: BusEvent = { name, data, ts: Date.now() };
    const keys = [name, '*'];
    for (let i = name.indexOf('.'); i > 0; i = name.indexOf('.', i + 1)) keys.push(name.slice(0, i) + '.*');
    for (const k of keys) {
      for (const fn of this.handlers.get(k) ?? []) {
        try { fn(e); } catch (err) { console.error(`[bus] handler voor ${name} faalde:`, err); }
      }
    }
  }
}
