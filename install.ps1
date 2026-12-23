<#
.SYNOPSIS
Installeert of werkt JARVIS (zonder desktopvenster) bij op Windows 10/11 x64. Bestaande gegevens blijven altijd staan.
.EXAMPLE
powershell -ExecutionPolicy Bypass -File install.ps1 -Lan
.EXAMPLE
powershell -ExecutionPolicy Bypass -File install.ps1 -Uninstall
#>
param([string]$Prefix = "$env:LOCALAPPDATA\Programs\JARVIS-Core", [string]$Data = "$env:LOCALAPPDATA\Jarvis", [string]$From = '', [int]$Port = 0, [switch]$Lan, [switch]$NoAutostart, [switch]$Uninstall)
$ErrorActionPreference = 'Stop'; $ProgressPreference = 'SilentlyContinue'; [Net.ServicePointManager]::SecurityProtocol = 'Tls12'
$repo = if ($env:JARVIS_REPO) { $env:JARVIS_REPO } else { 'Sjefke123/jarvis-ultimate' }
if (-not $From) { $From = "https://github.com/$repo/releases/latest/download" }
$task = 'JARVIS'; $tar = "$env:SystemRoot\System32\tar.exe"; $utf8 = New-Object Text.UTF8Encoding $false

function Stop-Jarvis {
  if (Get-ScheduledTask -TaskName $task -ErrorAction SilentlyContinue) { Stop-ScheduledTask -TaskName $task -ErrorAction SilentlyContinue }
  Get-CimInstance Win32_Process -Filter "Name='node.exe'" | Where-Object { $_.CommandLine -and $_.CommandLine.Contains("$Prefix\") } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
}
if ($Uninstall) {
  if (-not (Test-Path "$Prefix\launcher.mjs")) { throw "JARVIS is niet gevonden in $Prefix." }
  Stop-Jarvis; Unregister-ScheduledTask -TaskName $task -Confirm:$false -ErrorAction SilentlyContinue; Start-Sleep 1
  foreach ($x in 'versions', 'node', 'jarvis.cmd', 'start.vbs', 'launcher.mjs', 'current.txt', 'previous.txt', 'probation.txt', 'failed.txt', 'launcher.log', 'launcher.old.log') { Remove-Item "$Prefix\$x" -Recurse -Force -ErrorAction SilentlyContinue }
  if ((Test-Path $Prefix) -and -not (Get-ChildItem $Prefix -Force)) { Remove-Item $Prefix }
  Write-Host "JARVIS is verwijderd. Je gegevens staan nog in $Data"; return
}
if (-not [Environment]::Is64BitOperatingSystem) { throw 'Een 64-bits Windows is nodig.' }
if (-not (Test-Path $tar)) { throw 'tar.exe ontbreekt. Werk Windows 10 bij naar versie 1803 of nieuwer.' }
if ("$Data\".StartsWith("$Prefix\", 'OrdinalIgnoreCase')) { throw 'De gegevensmap mag niet in de programmamap liggen.' }
function Get-Part($name, $target) { if ($From -match '^https://') { Invoke-WebRequest "$From/$name" -OutFile $target -UseBasicParsing } elseif ($From -match '^\w+://') { throw 'Alleen https of een map is toegestaan.' } else { Copy-Item (Join-Path $From $name) $target } }
$tmp = Join-Path ([IO.Path]::GetTempPath()) ('jarvis-' + [guid]::NewGuid().ToString('N')); New-Item -ItemType Directory $tmp, "$tmp\data", "$Prefix\versions" -Force | Out-Null
$stage = $null
try {
  $node = "$Prefix\node\node.exe"
  $ok = (Test-Path $node) -and ([version](& $node -p 'process.versions.node') -ge [version]'22.18.0')
  if (-not $ok) {
    Write-Host 'Node.js ophalen...'; $n = 'https://nodejs.org/dist/latest-v22.x'; Invoke-WebRequest "$n/SHASUMS256.txt" -OutFile "$tmp\sums" -UseBasicParsing
    $line = Get-Content "$tmp\sums" | Where-Object { $_ -match '^([0-9a-f]{64})  (node-v[0-9.]+-win-x64\.zip)$' } | Select-Object -First 1; if (-not $line) { throw 'Geen Node.js gevonden.' }
    $sum, $file = $line -split '  '; Invoke-WebRequest "$n/$file" -OutFile "$tmp\$file" -UseBasicParsing
    if ((Get-FileHash "$tmp\$file" -Algorithm SHA256).Hash -ne $sum) { throw 'Het controlegetal van Node.js klopt niet.' }
    Expand-Archive "$tmp\$file" "$tmp\node"; Stop-Jarvis; Remove-Item "$Prefix\node" -Recurse -Force -ErrorAction SilentlyContinue; Move-Item (Get-ChildItem "$tmp\node" -Directory | Select-Object -First 1).FullName "$Prefix\node"
  }
  Write-Host 'JARVIS ophalen...'; Get-Part 'latest.json' "$tmp\latest.json"; $j = Get-Content "$tmp\latest.json" -Raw -Encoding UTF8 | ConvertFrom-Json; $v = $j.version
  if ($v -notmatch '^\d+\.\d+\.\d+$' -or $j.core.file -notmatch '^[\w.-]+\.tgz$' -or $j.core.sha256 -notmatch '^[0-9a-f]{64}$') { throw 'latest.json is ongeldig.' }
  Get-Part $j.core.file "$tmp\core.tgz"; if ((Get-FileHash "$tmp\core.tgz" -Algorithm SHA256).Hash -ne $j.core.sha256) { throw 'Het controlegetal van het pakket klopt niet. Er is niets geïnstalleerd.' }
  $stage = "$Prefix\versions\.$v"; Remove-Item $stage -Recurse -Force -ErrorAction SilentlyContinue; New-Item -ItemType Directory $stage | Out-Null
  & $tar -xzf "$tmp\core.tgz" -C $stage; if ($LASTEXITCODE) { throw 'Uitpakken mislukt.' }
  Write-Host "Versie $v testen..."; $p = Start-Process $node -ArgumentList '--disable-warning=ExperimentalWarning', "`"$stage\dist\jarvis.mjs`"", 'selftest', '--data', "`"$tmp\data`"" -Wait -PassThru -NoNewWindow -RedirectStandardOutput "$tmp\out.log" -RedirectStandardError "$tmp\err.log"
  if ($p.ExitCode) { Get-Content "$tmp\out.log", "$tmp\err.log" -Tail 20 | Write-Host; throw "De zelftest van versie $v is mislukt. Er is niets veranderd." }
  Stop-Jarvis; $old = if (Test-Path "$Prefix\current.txt") { (Get-Content "$Prefix\current.txt" -Raw).Trim() } else { '' }
  Copy-Item "$stage\launcher.mjs" "$Prefix\launcher.mjs" -Force; Remove-Item "$Prefix\versions\$v" -Recurse -Force -ErrorAction SilentlyContinue; Move-Item $stage "$Prefix\versions\$v"; $stage = $null
  if ($old -and $old -ne $v -and (Test-Path "$Prefix\versions\$old")) { [IO.File]::WriteAllText("$Prefix\previous.txt", "$old`n", $utf8); [IO.File]::WriteAllText("$Prefix\probation.txt", "$v`n", $utf8) }
  [IO.File]::WriteAllText("$Prefix\current.txt", "$v`n", $utf8)
  New-Item -ItemType Directory $Data -Force | Out-Null
  $opt = 'serve'; if ($Port) { $opt += " --port $Port" }; if ($Lan) { $opt += ' --host 0.0.0.0' }
  [IO.File]::WriteAllText("$Prefix\jarvis.cmd", "@echo off`r`nchcp 65001 >nul`r`nif not defined JARVIS_DATA set `"JARVIS_DATA=$Data`"`r`n`"%~dp0node\node.exe`" `"%~dp0launcher.mjs`" %*`r`n", $utf8)
  # Start zonder zwart venster.
  [IO.File]::WriteAllText("$Prefix\start.vbs", "CreateObject(`"WScript.Shell`").Run `"`"`"$Prefix\jarvis.cmd`"`" $opt`", 0, True`r`n", [Text.Encoding]::Unicode)
  if ($NoAutostart) { Write-Host "JARVIS $v is geinstalleerd. Starten: `"$Prefix\jarvis.cmd`" $opt" }
  else {
    $a = New-ScheduledTaskAction -Execute 'wscript.exe' -Argument "`"$Prefix\start.vbs`""; $t = New-ScheduledTaskTrigger -AtLogOn -User "$env:USERDOMAIN\$env:USERNAME"
    $s = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -ExecutionTimeLimit ([TimeSpan]::Zero) -RestartCount 3 -RestartInterval (New-TimeSpan -Minutes 1)
    Register-ScheduledTask -TaskName $task -Action $a -Trigger $t -Settings $s -Description 'JARVIS Ultimate' -Force | Out-Null; Start-ScheduledTask -TaskName $task; Write-Host "JARVIS $v draait en start voortaan mee met Windows."
  }
  $pp = if ($Port) { $Port } else { 7700 }; Write-Host "Open: http://127.0.0.1:$pp"; Write-Host "Gegevens: $Data"
} finally { if ($stage) { Remove-Item $stage -Recurse -Force -ErrorAction SilentlyContinue }; Remove-Item $tmp -Recurse -Force -ErrorAction SilentlyContinue }
