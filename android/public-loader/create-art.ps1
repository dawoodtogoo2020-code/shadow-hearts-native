Add-Type -AssemblyName System.Drawing
$dir=Split-Path -Parent $MyInvocation.MyCommand.Path
function Draw-Backdrop($w,$h,$path,$icon) {
 $b=New-Object System.Drawing.Bitmap $w,$h
 $g=[System.Drawing.Graphics]::FromImage($b)
 $g.SmoothingMode=[System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
 $rect=New-Object System.Drawing.Rectangle 0,0,$w,$h
 $bg=New-Object System.Drawing.Drawing2D.LinearGradientBrush $rect,([System.Drawing.Color]::FromArgb(13,17,29)),([System.Drawing.Color]::FromArgb(39,25,38)),45
 $g.FillRectangle($bg,$rect)
 $sx=$w/1440.0; $sy=$h/811.0
 $g.ScaleTransform($sx,$sy)
 $pen=New-Object System.Drawing.Pen ([System.Drawing.Color]::FromArgb(75,165,121,96)),3
 for ($i=0;$i -lt 6;$i++) { $inset=80+$i*32; $g.DrawRectangle($pen,$inset,$inset,1440-2*$inset,811-2*$inset) }
 $pen2=New-Object System.Drawing.Pen ([System.Drawing.Color]::FromArgb(115,193,142,105)),5
 $g.DrawEllipse($pen2,440,125,560,560)
 $g.DrawEllipse($pen,490,175,460,460)
 $g.DrawLine($pen,720,125,720,685); $g.DrawLine($pen,440,405,1000,405)
 $points=[System.Drawing.PointF[]]@((New-Object System.Drawing.PointF 720,245),(New-Object System.Drawing.PointF 850,405),(New-Object System.Drawing.PointF 720,565),(New-Object System.Drawing.PointF 590,405))
 $g.DrawPolygon($pen2,$points)
 $g.Dispose(); $bg.Dispose(); $pen.Dispose(); $pen2.Dispose(); $b.Save($path,[System.Drawing.Imaging.ImageFormat]::Png); $b.Dispose()
}
Draw-Backdrop 1440 811 (Join-Path $dir 'launcher-geometric.png') $false
Draw-Backdrop 512 512 (Join-Path $dir 'listing-icon.png') $true
