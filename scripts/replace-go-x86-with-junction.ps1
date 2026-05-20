$ErrorActionPreference = 'Stop'

$goRoot = 'C:\Go'
$oldRoot = 'C:\Program Files (x86)\Go'
$outDir = 'C:\ai\.tmp'
$outFile = Join-Path $outDir 'replace-go-x86-with-junction.out'

New-Item -ItemType Directory -Force -Path $outDir | Out-Null

if (!(Test-Path (Join-Path $goRoot 'bin\go.exe'))) {
    throw "64-bit Go is missing at $goRoot"
}

if (Test-Path $oldRoot) {
    $oldItem = Get-Item $oldRoot
    if ($oldItem.LinkType -eq 'Junction' -or $oldItem.LinkType -eq 'SymbolicLink') {
        Remove-Item -LiteralPath $oldRoot -Force
    }
    else {
        $backup = "C:\Program Files (x86)\Go-386-backup-$(Get-Date -Format yyyyMMddHHmmss)"
        Move-Item -LiteralPath $oldRoot -Destination $backup
        "backup=$backup" | Set-Content -Path $outFile -Encoding UTF8
    }
}

New-Item -ItemType Junction -Path $oldRoot -Target $goRoot | Out-Null

& (Join-Path $oldRoot 'bin\go.exe') version | Add-Content -Path $outFile -Encoding UTF8
& (Join-Path $oldRoot 'bin\go.exe') env GOOS GOARCH GOHOSTOS GOHOSTARCH GOROOT | Add-Content -Path $outFile -Encoding UTF8
"junction=$oldRoot -> $goRoot" | Add-Content -Path $outFile -Encoding UTF8
