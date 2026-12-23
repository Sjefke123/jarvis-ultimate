/** Judges a shell command before it runs. Rules are conservative: unknown means "changes something". */
export type CommandRisk = 'read' | 'change' | 'danger' | 'blocked';
export interface Verdict { risk: CommandRisk; reason: string }

/** Never executed for an AI, a skill or an automation, whatever the settings are. */
const BLOCKED: [RegExp, string][] = [
  [/\brm\s+(-[a-z]*\s+)*(-[a-z]*r[a-z]*f|-[a-z]*f[a-z]*r|--recursive\s+--force)[a-z]*\s+(--no-preserve-root\s+)?["']?(\/|\/\*|~\/?|\$HOME\/?|\/(bin|boot|dev|etc|home|lib|root|sbin|usr|var)\/?\*?)["']?(\s|$|;|&)/i, 'wist het hele systeem of een systeemmap'],
  [/:\(\)\s*\{\s*:\|:&\s*\}\s*;:/, 'forkbom'],
  [/\b(dd|cat|cp|tee)\b[^|;&]*(of=|>\s*|\s)\/dev\/(sd|nvme|vd|hd|mmcblk)[a-z0-9]*/i, 'schrijft rechtstreeks naar een schijf'],
  [/>\s*\/dev\/(sd|nvme|vd|hd|mmcblk)/i, 'schrijft rechtstreeks naar een schijf'],
  [/\b(ufw\s+disable|iptables\s+(-F|--flush)|nft\s+flush\s+ruleset|setenforce\s+0|systemctl\s+(stop|disable|mask)\s+(ufw|firewalld|nftables|apparmor|fail2ban|clamav\S*|crowdsec))/i, 'schakelt beveiliging uit'],
  [/Set-MpPreference\b.*Disable|netsh\s+advfirewall\s+set\s+\S+\s+state\s+off|Set-NetFirewallProfile\b.*-Enabled\s+(False|\$false)|sc(\.exe)?\s+(stop|delete|config)\s+(WinDefend|mpssvc|wscsvc)/i, 'schakelt beveiliging uit'],
  [/\b(vssadmin|wmic\s+shadowcopy)\b.*delete|wbadmin\s+delete|bcdedit\b.*recoveryenabled\s+no/i, 'verwijdert herstelpunten'],
  [/\b(nc|ncat|netcat)\b[^|;&]*\s-e\s|\/dev\/tcp\/\d|bash\s+-i\s*>&/i, 'opent een externe shell'],
  [/\b(history\s+-c|shred\s+[^|;&]*\/var\/log|rm\s+[^|;&]*\/var\/log\/(auth|syslog|audit))/i, 'wist sporen in logboeken'],
];
const DANGER: [RegExp, string][] = [
  [/\brm\s|\bunlink\b|\brmdir\b|\bdel\s|\berase\s|\brd\s+\/s|Remove-Item|\bshred\b|\btruncate\b/i, 'verwijdert bestanden'],
  [/\bmkfs|\bwipefs|\bfdisk|\bparted|\bdiskpart|\bformat(\.com)?\s+[a-z]:|Format-Volume|Clear-Disk|Initialize-Disk/i, 'formatteert of wijzigt een schijf'],
  [/\b(shutdown|reboot|poweroff|halt)\b|systemctl\s+(reboot|poweroff|halt)|Restart-Computer|Stop-Computer/i, 'start het systeem opnieuw op of sluit het af'],
  [/\b(curl|wget|iwr|irm|Invoke-WebRequest|Invoke-RestMethod)\b[^|;]*\|\s*(sudo\s+)?(ba|z|da)?sh\b|\b(iex|Invoke-Expression)\b/i, 'voert code van internet uit'],
  [/\b(userdel|useradd|usermod|passwd|chpasswd|visudo|net\s+user|New-LocalUser|Remove-LocalUser)\b/i, 'wijzigt gebruikers'],
  [/\bchmod\s+(-R\s+)?(777|a\+rwx)|\bchown\s+-R|\bicacls\b.*\/grant|\btakeown\b/i, 'wijzigt rechten'],
  [/\breg(\.exe)?\s+(add|delete|import)|Set-ItemProperty\s+.*HK(LM|CU)|New-ItemProperty/i, 'wijzigt het register'],
  [/\bapt(-get)?\s+(remove|purge|autoremove|dist-upgrade|full-upgrade)|\bdpkg\s+(-r|-P|--purge)|\bdocker\s+(rm|rmi|system\s+prune|volume\s+(rm|prune)|compose\s+down)|\bwinget\s+uninstall/i, 'verwijdert software of containers'],
  [/\bcrontab\s+-r|\bgit\s+(push\s+.*(-f|--force)|reset\s+--hard|clean\s+-[a-z]*f)/i, 'gooit wijzigingen weg'],
  [/\b(sudo|su|doas|runas|pkexec)\b/i, 'gebruikt beheerdersrechten'],
];
const READ_ONLY = new Set(['ls', 'dir', 'cat', 'type', 'head', 'tail', 'less', 'more', 'df', 'du', 'free', 'uptime', 'whoami', 'id', 'hostname', 'uname', 'date', 'pwd', 'echo', 'ps', 'top', 'pgrep', 'which', 'where', 'whereis', 'stat', 'file', 'wc', 'sort', 'uniq', 'grep', 'egrep', 'rg', 'cut', 'tr', 'lsblk', 'lscpu', 'lsusb', 'lspci', 'ip', 'ss', 'netstat', 'ping', 'dig', 'nslookup', 'host', 'traceroute', 'journalctl', 'dmesg', 'sensors', 'nvidia-smi', 'vmstat', 'iostat', 'ver', 'systeminfo', 'tasklist', 'ipconfig', 'ifconfig', 'get-process', 'get-service', 'get-childitem', 'get-content', 'get-date', 'get-psdrive', 'get-ciminstance', 'get-computerinfo', 'get-eventlog', 'get-winevent', 'get-nettcpconnection', 'select-object', 'where-object', 'sort-object', 'format-table', 'format-list', 'measure-object', 'convertto-json', 'select-string', 'out-string', 'true', 'test', 'printenv', 'last', 'w', 'who', 'findmnt', 'nproc', 'basename', 'dirname', 'realpath', 'readlink', 'md5sum', 'sha256sum', 'jq', 'column', 'nl', 'tree', 'locale', 'timedatectl', 'hostnamectl', 'loginctl']);
const READ_SUB: Record<string, RegExp> = {
  git: /^git\s+(status|log|diff|show|branch(\s+-[av]+)?|remote(\s+-v)?|rev-parse|ls-files|describe|blame|shortlog|tag(\s+-l)?)\b/, docker: /^docker\s+(ps|images|logs|stats|inspect|info|version|top|port|diff|system\s+df|compose\s+(ps|ls|logs|config|images|top))\b/,
  systemctl: /^systemctl\s+(status|list-\S+|is-\S+|show|cat)\b/, apt: /^apt\s+(list|show|search|policy)\b/, 'apt-cache': /^apt-cache\b/, dpkg: /^dpkg\s+(-l|-L|-s|--list|--status)\b/, npm: /^npm\s+(ls|list|view|outdated|audit(?!\s+fix)|-v|--version)\b/,
  node: /^node\s+(-v|--version)$/, python: /^python3?\s+(-V|--version)$/, python3: /^python3\s+(-V|--version)$/, java: /^java\s+-version$/, winget: /^winget\s+(list|search|show|--version)\b/, ufw: /^ufw\s+status\b/, crontab: /^crontab\s+-l$/, tailscale: /^tailscale\s+(status|ip|ping|version|netcheck)\b/, find: /^find\b(?!.*(-delete|-exec|-ok|-fprint))/, sed: /^sed\s+-n\b(?!.*\s-i)/, awk: /^awk\b(?!.*(system\s*\(|>\s*"|\|\s*"))/,
};

export function judgeCommand(cmd: string): Verdict {
  const c = cmd.trim();
  for (const [re, why] of BLOCKED) if (re.test(c)) return { risk: 'blocked', reason: why };
  for (const [re, why] of DANGER) if (re.test(c)) return { risk: 'danger', reason: why };
  if (isReadOnly(c)) return { risk: 'read', reason: 'alleen lezen' };
  return { risk: 'change', reason: 'kan iets wijzigen' };
}

function isReadOnly(c: string): boolean {
  // Redirections to files, command substitution and background jobs are never treated as read-only.
  if (/[`]|\$\(|<\(|(^|[^&])&([^&>]|$)/.test(c) || />(?!\s*(\/dev\/null|&\d))/.test(c.replace(/\d?>&\d/g, '').replace(/\d?>\s*\/dev\/null/g, '')) || /\n/.test(c)) return false;
  return c.split(/\|\||&&|;|\|/).map((p) => p.trim()).filter(Boolean).every((p) => {
    const words = p.replace(/^(LC_ALL|LANG|TZ)=\S+\s+/, '').split(/\s+/), name = words[0].toLowerCase().replace(/\.exe$/, '');
    if (name === 'ip' && /\b(add|del|set|flush|link\s+set)\b/.test(p)) return false;
    if (name === 'journalctl' && /--(vacuum|rotate|flush)/.test(p)) return false;
    if (name === 'date' && /\s(-s|--set)\b/.test(p)) return false;
    if (name === 'hostname' && words.length > 1 && !words[1].startsWith('-')) return false;
    if (/^(timedatectl|hostnamectl|loginctl)$/.test(name) && /\b(set-|terminate|kill|lock|enable|disable)/.test(p)) return false;
    if (name === 'sort' && /\s-o\b/.test(p)) return false;
    return READ_ONLY.has(name) || !!READ_SUB[name]?.test(p);
  });
}
