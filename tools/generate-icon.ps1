# Generates the Pageport desktop icon (PNG + multi-size ICO) from vector-like drawings.
# Small sizes (16/24/32 px) use a simplified, bolder drawing so they stay readable in the
# Windows taskbar/tray instead of turning into mush.
# Usage: powershell -ExecutionPolicy Bypass -File tools/generate-icon.ps1
Add-Type -AssemblyName System.Drawing

$root = Split-Path -Parent $PSScriptRoot
$iconsDir = Join-Path $root "desktopApp\icons"
$resDir = Join-Path $root "desktopApp\src\main\resources"
New-Item -ItemType Directory -Force -Path $iconsDir, $resDir | Out-Null

function Brush([string]$hex) { New-Object System.Drawing.SolidBrush ([System.Drawing.ColorTranslator]::FromHtml($hex)) }

function New-RoundedPath([single]$x, [single]$y, [single]$w, [single]$h, [single]$r) {
    $p = New-Object System.Drawing.Drawing2D.GraphicsPath
    $p.AddArc($x, $y, $r, $r, 180, 90)
    $p.AddArc($x + $w - $r, $y, $r, $r, 270, 90)
    $p.AddArc($x + $w - $r, $y + $h - $r, $r, $r, 0, 90)
    $p.AddArc($x, $y + $h - $r, $r, $r, 90, 90)
    $p.CloseFigure()
    return $p
}

function New-PageportBitmap([int]$size) {
    $bmp = New-Object System.Drawing.Bitmap $size, $size, ([System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
    $g.Clear([System.Drawing.Color]::Transparent)
    $s = $size / 512.0
    $g.ScaleTransform($s, $s)

    # Rounded background (same in both variants)
    $bg = New-RoundedPath 0 0 512 512 96
    $g.FillPath((Brush "#0B4F6C"), $bg)

    if ($size -le 32) {
        # Simplified variant for tiny sizes: big page, two thick lines, stamp fully inside.
        $page = New-RoundedPath 118 84 276 344 36
        $g.FillPath((Brush "#FFF8EC"), $page)
        $pen = New-Object System.Drawing.Pen ([System.Drawing.ColorTranslator]::FromHtml("#0B4F6C")), 36
        $pen.StartCap = [System.Drawing.Drawing2D.LineCap]::Round
        $pen.EndCap = [System.Drawing.Drawing2D.LineCap]::Round
        $g.DrawLine($pen, 180, 196, 300, 196)
        $g.DrawLine($pen, 180, 286, 336, 286)
        $g.FillEllipse((Brush "#F28C28"), 254, 276, 136, 136)
        $plane = New-Object System.Drawing.Point[] 4
        $plane[0] = New-Object System.Drawing.Point(362, 316)
        $plane[1] = New-Object System.Drawing.Point(282, 342)
        $plane[2] = New-Object System.Drawing.Point(312, 357)
        $plane[3] = New-Object System.Drawing.Point(326, 384)
        $g.FillPolygon((Brush "#FFFFFF"), $plane)
        $g.Dispose()
        return $bmp
    }

    # Detailed variant for 48 px and above.
    $wave1 = New-Object System.Drawing.Drawing2D.GraphicsPath
    $wave1.AddBezier(0, 380, 140, 330, 240, 430, 512, 330)
    $wave1.AddLine(512, 512); $wave1.AddLine(0, 512); $wave1.CloseFigure()
    $g.SetClip($bg)
    $g.FillPath((Brush "#0D5E80"), $wave1)
    $wave2 = New-Object System.Drawing.Drawing2D.GraphicsPath
    $wave2.AddBezier(0, 450, 160, 410, 300, 490, 512, 420)
    $wave2.AddLine(512, 512); $wave2.AddLine(0, 512); $wave2.CloseFigure()
    $g.FillPath((Brush "#093E56"), $wave2)
    $g.ResetClip()

    $sheet = New-Object System.Drawing.Drawing2D.GraphicsPath
    $sheet.AddArc(150, 78, 40, 40, 180, 90)      # top-left corner, ends at (170, 78)
    $sheet.AddLine(170, 78, 330, 78)             # top edge
    $sheet.AddLine(330, 78, 390, 138)            # folded corner diagonal
    $sheet.AddLine(390, 138, 390, 420)           # right edge
    $sheet.AddArc(350, 420, 40, 40, 0, 90)       # bottom-right corner, ends at (370, 460)
    $sheet.AddLine(370, 460, 170, 460)           # bottom edge
    $sheet.AddArc(150, 420, 40, 40, 90, 90)      # bottom-left corner, ends at (150, 440)
    $sheet.CloseFigure()
    $g.FillPath((Brush "#FFF8EC"), $sheet)
    $fold = New-Object System.Drawing.Point[] 3
    $fold[0] = New-Object System.Drawing.Point(330, 78)
    $fold[1] = New-Object System.Drawing.Point(390, 138)
    $fold[2] = New-Object System.Drawing.Point(330, 138)
    $g.FillPolygon((Brush "#EBD4AE"), $fold)

    $pen = New-Object System.Drawing.Pen ([System.Drawing.ColorTranslator]::FromHtml("#0B4F6C")), 20
    $pen.StartCap = [System.Drawing.Drawing2D.LineCap]::Round
    $pen.EndCap = [System.Drawing.Drawing2D.LineCap]::Round
    $g.DrawLine($pen, 195, 210, 318, 210)
    $g.DrawLine($pen, 195, 268, 345, 268)
    $g.DrawLine($pen, 195, 326, 276, 326)

    # Stamp fully inside the sheet so it never looks cut off at the edge.
    $g.FillEllipse((Brush "#F28C28"), 270, 300, 120, 120)
    $plane = New-Object System.Drawing.Point[] 4
    $plane[0] = New-Object System.Drawing.Point(368, 322)
    $plane[1] = New-Object System.Drawing.Point(282, 350)
    $plane[2] = New-Object System.Drawing.Point(312, 363)
    $plane[3] = New-Object System.Drawing.Point(326, 390)
    $g.FillPolygon((Brush "#FFFFFF"), $plane)

    $g.Dispose()
    return $bmp
}

$sizes = 16, 24, 32, 48, 64, 128, 256, 512
$pngs = @{}
foreach ($sz in $sizes) {
    $bmp = New-PageportBitmap $sz
    $ms = New-Object System.IO.MemoryStream
    $bmp.Save($ms, [System.Drawing.Imaging.ImageFormat]::Png)
    $pngs[$sz] = $ms.ToArray()
    $bmp.Dispose()
}

[System.IO.File]::WriteAllBytes((Join-Path $iconsDir "pageport.png"), $pngs[512])
[System.IO.File]::WriteAllBytes((Join-Path $resDir "pageport.png"), $pngs[256])

# ICO with PNG-compressed images (16..256)
$icoSizes = 16, 24, 32, 48, 64, 128, 256
$count = $icoSizes.Count
$out = New-Object System.IO.MemoryStream
$bw = New-Object System.IO.BinaryWriter $out
$bw.Write([UInt16]0); $bw.Write([UInt16]1); $bw.Write([UInt16]$count)
$offset = 6 + 16 * $count
foreach ($sz in $icoSizes) {
    $data = $pngs[$sz]
    $dim = if ($sz -ge 256) { 0 } else { $sz }
    $bw.Write([byte]$dim); $bw.Write([byte]$dim); $bw.Write([byte]0); $bw.Write([byte]0)
    $bw.Write([UInt16]1); $bw.Write([UInt16]32)
    $bw.Write([UInt32]$data.Length); $bw.Write([UInt32]$offset)
    $offset += $data.Length
}
foreach ($sz in $icoSizes) { $bw.Write($pngs[$sz]) }
$bw.Flush()
[System.IO.File]::WriteAllBytes((Join-Path $iconsDir "pageport.ico"), $out.ToArray())
$bw.Dispose(); $out.Dispose()
Write-Output "Generated pageport.png (512), pageport.ico (16..256) and resources/pageport.png (256)"
