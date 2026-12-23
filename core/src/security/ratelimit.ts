/** Token bucket per key. */
export class RateLimiter {
  private buckets = new Map<string, { tokens: number; ts: number }>();
  private capacity: number; private perSec: number;
  constructor(capacity: number, perSec: number) { this.capacity = capacity; this.perSec = perSec; }

  /** Returns 0 when allowed, otherwise the number of seconds to wait. */
  take(key: string, cost = 1): number {
    const t = Date.now(), b = this.buckets.get(key) ?? { tokens: this.capacity, ts: t };
    b.tokens = Math.min(this.capacity, b.tokens + ((t - b.ts) / 1000) * this.perSec); b.ts = t;
    this.buckets.set(key, b);
    if (this.buckets.size > 5000) for (const [k, v] of this.buckets) if (t - v.ts > 600_000) this.buckets.delete(k);
    if (b.tokens >= cost) { b.tokens -= cost; return 0; }
    return Math.ceil((cost - b.tokens) / this.perSec);
  }
  reset(key: string): void { this.buckets.delete(key); }
}
