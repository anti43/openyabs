# Embeds a WiX language transform (.mst) into a base .msi package and registers
# its LCID in the MSI SummaryInformation Template property (e.g. x64;1033,1031),
# so Windows Installer automatically picks the localized UI on matching systems.
param(
    [Parameter(Mandatory = $true)][string]$MsiPath,
    [Parameter(Mandatory = $true)][string]$MstPath,
    [Parameter(Mandatory = $true)][string]$Lcid
)

$ErrorActionPreference = 'Stop'

$msiFull = (Resolve-Path $MsiPath).Path
$mstFull = (Resolve-Path $MstPath).Path

$installer = New-Object -ComObject WindowsInstaller.Installer
$db = $null
$view = $null
$rec = $null
$sum = $null

try {
    # msiOpenDatabaseModeTransact = 1
    $db = $installer.OpenDatabase($msiFull, 1)

    $view = $db.OpenView("SELECT ``Name``,``Data`` FROM _Storages")
    $view.Execute()
    $rec = $installer.CreateRecord(2)
    $rec.StringData(1) = $Lcid
    $rec.SetStream(2, $mstFull)
    # msiViewModifyAssign = 7
    $view.Modify(7, $rec)
    $view.Close()

    [void][Runtime.InteropServices.Marshal]::ReleaseComObject($rec); $rec = $null
    [void][Runtime.InteropServices.Marshal]::ReleaseComObject($view); $view = $null

    # PID_TEMPLATE = 7 (e.g. "x64;1033" -> "x64;1033,1031")
    $sum = $db.SummaryInformation(1)
    $tpl = $sum.Property(7)
    if ($tpl -notmatch "(?:^|[;,])$([regex]::Escape($Lcid))(?:$|,)") {
        $sum.Property(7) = "$tpl,$Lcid"
    }
    $newTpl = $sum.Property(7)
    $sum.Persist()
    [void][Runtime.InteropServices.Marshal]::ReleaseComObject($sum); $sum = $null

    $db.Commit()
    Write-Host "Embedded language transform $Lcid into $(Split-Path -Leaf $msiFull) (Template: $tpl -> $newTpl)"
} finally {
    if ($rec -ne $null) { [void][Runtime.InteropServices.Marshal]::ReleaseComObject($rec) }
    if ($view -ne $null) { [void][Runtime.InteropServices.Marshal]::ReleaseComObject($view) }
    if ($sum -ne $null) { [void][Runtime.InteropServices.Marshal]::ReleaseComObject($sum) }
    if ($db -ne $null) { [void][Runtime.InteropServices.Marshal]::ReleaseComObject($db) }
    if ($installer -ne $null) { [void][Runtime.InteropServices.Marshal]::ReleaseComObject($installer) }
    [GC]::Collect()
    [GC]::WaitForPendingFinalizers()
}
