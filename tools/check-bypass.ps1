# Night Order V2.0 Stage 1 - bypass-path gate
# Usage:
#   powershell -ExecutionPolicy Bypass -File tools/check-bypass.ps1
#   powershell -ExecutionPolicy Bypass -File tools/check-bypass.ps1 -Strict
#
# Notes: baseline v2.7 (rumian) still has legacy direct calls; they are listed as
# "MIGRATE" and must be removed one by one during stage 1. When every migrate item
# is gone, -Strict must report zero violations (enabled from step 3 on).

param([switch]$Strict)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$src = Join-Path $root 'app\src\main\java'
if (-not (Test-Path $src)) { Write-Error "source dir not found: $src"; exit 2 }

$rules = @(
    @{ Id='BP-1';  Pattern='Prefs\.setManualUntil\(';        Desc='direct manual_until write';
       Allowed=@('Prefs.java','LockStateStore.java','LockManager.java','BootReceiver.java','RecoveryManager.java');
       Migrate=@('MainActivity.java','ManualLockActivity.java','EmergencyUnlockActivity.java','LockService.java') },
    @{ Id='BP-2';  Pattern='Prefs\.setBypassUntil\(';        Desc='direct bypass_until write';
       Allowed=@('Prefs.java','LockStateStore.java','LockManager.java','BootReceiver.java','RecoveryManager.java');
       Migrate=@('MainActivity.java','LockService.java','EmergencyUnlockActivity.java') },
    @{ Id='BP-5';  Pattern='Strict\.disable\(';             Desc='direct strict-mode disable';
       Allowed=@('StrictModeController.java','RecoveryManager.java','BootReceiver.java','LockManager.java');
       Migrate=@('MainActivity.java','LockService.java','AppPickerActivity.java') },
    @{ Id='BP-7';  Pattern='new ProcessBuilder\(';          Desc='su process outside RootManager';
       Allowed=@('RootShell.java','RootManager.java'); Migrate=@() },
    @{ Id='BP-8';  Pattern='LockService\.stop\(';           Desc='direct lock service stop';
       Allowed=@('LockManager.java','RecoveryManager.java','BootHealthManager.java','LockService.java');
       Migrate=@('MainActivity.java') },
    @{ Id='BP-18'; Pattern='recovery_flag';                 Desc='recovery flag access outside RecoveryManager';
       Allowed=@('RecoveryManager.java'); Migrate=@() },
    @{ Id='BP-20'; Pattern='hideOverlaySync\(';             Desc='overlay control outside LockService';
       Allowed=@('LockService.java','LockManager.java','RecoveryManager.java'); Migrate=@() },
    @{ Id='BP-19'; Pattern="state\s*=\s*'SUCCEEDED'";       Desc='request->SUCCEEDED outside Reconciler';
       Allowed=@('Reconciler.java','LockManager.java'); Migrate=@() },
    @{ Id='BP-21'; Pattern='Intent\.ACTION_DIAL|Settings\.ACTION_SETTINGS'; Desc='direct system entry intent outside SystemEntryManager';
       Allowed=@('SystemEntryManager.java'); Migrate=@() },
    @{ Id='BP-22'; Pattern='clearRuntime\(';                Desc='authoritative lock clear outside allowed managers';
       Allowed=@('LockStateStore.java','RecoveryManager.java','LockManager.java','ManualLock.java','BootHealthManager.java','PlanEngine.java');
       Migrate=@() }
)

$files = Get-ChildItem -Path $src -Recurse -Filter *.java -File
$findings = @()

foreach ($rule in $rules) {
    foreach ($f in $files) {
        $name = $f.Name
        $matches = Select-String -Path $f.FullName -Pattern $rule.Pattern -AllMatches
        foreach ($m in $matches) {
            $status = if ($rule.Allowed -contains $name) { 'ALLOWED' }
                      elseif ($rule.Migrate -contains $name) { 'MIGRATE' }
                      else { 'VIOLATION' }
            if ($status -ne 'ALLOWED') {
                $findings += [pscustomobject]@{
                    Rule=$rule.Id; Status=$status; File=$name; Line=$m.LineNumber;
                    Desc=$rule.Desc; Code=$m.Line.Trim()
                }
            }
        }
    }
}

if ($findings.Count -eq 0) {
    Write-Host "[OK] gate passed: no bypass-path hits."
    exit 0
}

$findings | Sort-Object Status,Rule,File,Line | Format-Table -AutoSize | Out-String | Write-Host

$violations = @($findings | Where-Object { $_.Status -eq 'VIOLATION' }).Count
$migrate = @($findings | Where-Object { $_.Status -eq 'MIGRATE' }).Count
Write-Host "SUMMARY: VIOLATION=$violations MIGRATE=$migrate"

if ($Strict -and ($violations -gt 0 -or $migrate -gt 0)) {
    Write-Host "[FAIL] strict mode: bypass paths not fully closed." -ForegroundColor Red
    exit 1
}
Write-Host "[WARN] report mode: items above are pending migration/fix." -ForegroundColor Yellow
exit 0
