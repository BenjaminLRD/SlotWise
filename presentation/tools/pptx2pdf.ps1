param([Parameter(Mandatory)][string]$Pptx, [Parameter(Mandatory)][string]$Pdf)
$ErrorActionPreference = 'Stop'
$app = New-Object -ComObject PowerPoint.Application
try {
    $p = $app.Presentations.Open($Pptx, $true, $false, $false)   # read-only, untitled, no window
    "slides: $($p.Slides.Count)"
    $p.SaveAs($Pdf, 32)                                           # ppSaveAsPDF
    $p.Close()
} finally { $app.Quit() }
