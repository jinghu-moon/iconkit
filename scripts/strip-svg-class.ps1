# scripts/strip-svg-class.ps1
[CmdletBinding(SupportsShouldProcess)]
param(
    # 目标目录（递归处理）或单个 .svg 文件，默认指向自绘目录
    [string]$Path = (Join-Path $PSScriptRoot '../assets/custom')
)

$ErrorActionPreference = "Stop"

$target = Get-Item -LiteralPath $Path
$files = if ($target.PSIsContainer) {
    Get-ChildItem -LiteralPath $target.FullName -Filter "*.svg" -File -Recurse
} else {
    if ($target.Extension -ine '.svg') {
        throw "目标文件必须是 SVG: $($target.FullName)"
    }
    @($target)
}

if ($files.Count -eq 0) {
    Write-Host "未找到 SVG 文件: $($target.FullName)" -ForegroundColor Yellow
    exit 0
}

$utf8NoBom = [System.Text.UTF8Encoding]::new($false, $true)
$xmlSettings = [System.Xml.XmlReaderSettings]::new()
$xmlSettings.DtdProcessing = [System.Xml.DtdProcessing]::Prohibit
$xmlSettings.XmlResolver = $null
$xmlSettings.CloseInput = $true

$stylesheetXPath = @'
//processing-instruction('xml-stylesheet')
| //*[local-name()='style']
| //*[local-name()='link' and
    contains(concat(' ', normalize-space(translate(@rel, 'ABCDEFGHIJKLMNOPQRSTUVWXYZ', 'abcdefghijklmnopqrstuvwxyz')), ' '), ' stylesheet ')]
'@

# XML 解析用于校验与识别样式表。替换时保留原始文本，避免重排属性或换行。
$xmlTokens = '(?s)<!--.*?-->|<!\[CDATA\[.*?\]\]>|<\?.*?\?>|(?<startTag><(?![!?/])(?:[^<"''>]|"[^"]*"|''[^'']*'')*>)'
$xmlAttributes = '[ \t\r\n]+(?<name>[^ \t\r\n=<>/]+)[ \t\r\n]*=[ \t\r\n]*(?:"[^"]*"|''[^'']*'')'
$changed = 0
$written = 0
$skippedStyle = 0

foreach ($file in $files) {
    $reader = [System.IO.StreamReader]::new($file.FullName, $utf8NoBom, $true)
    try {
        $content = $reader.ReadToEnd()
        $encoding = $reader.CurrentEncoding
    } finally {
        $reader.Dispose()
    }

    $document = [System.Xml.XmlDocument]::new()
    $xmlReader = [System.Xml.XmlReader]::Create([System.IO.StringReader]::new($content), $xmlSettings)
    try {
        $document.Load($xmlReader)
    } catch [System.Xml.XmlException] {
        throw "无法解析 SVG $($file.FullName)：$($_.Exception.Message)"
    } finally {
        $xmlReader.Dispose()
    }

    if ($document.DocumentElement.LocalName -cne 'svg') {
        throw "文件的根元素必须是 svg: $($file.FullName)"
    }
    $stylesheet = $document.SelectSingleNode($stylesheetXPath)
    if ($stylesheet) {
        Write-Warning "跳过（包含样式表）: $($file.FullName)"
        $skippedStyle++
        continue
    }

    $updated = [regex]::Replace(
        $content,
        $xmlTokens,
        {
            param($token)
            if (-not $token.Groups['startTag'].Success) {
                return $token.Value
            }
            [regex]::Replace(
                $token.Value,
                $xmlAttributes,
                {
                    param($attribute)
                    if ($attribute.Groups['name'].Value -ceq 'class') {
                        return ''
                    }
                    return $attribute.Value
                }
            )
        }
    )

    if ($updated -cne $content) {
        $changed++
        if ($PSCmdlet.ShouldProcess($file.FullName, "移除 class 属性")) {
            [System.IO.File]::WriteAllText($file.FullName, $updated, $encoding)
            $written++
            Write-Host "已更新: $($file.FullName)" -ForegroundColor Green
        }
    }
}

Write-Host "`n扫描 $($files.Count) 个文件，匹配 $changed 个，写入 $written 个，因样式表跳过 $skippedStyle 个。" -ForegroundColor Cyan
