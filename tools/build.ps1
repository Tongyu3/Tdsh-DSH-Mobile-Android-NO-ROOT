# 构建 DshMobile（把交接文档第 3 节那串命令固化成脚本，免得每次手打）。
#
# 用法（在仓库根目录，或任意位置都行 —— 脚本自己找仓库根）：
#   pwsh -File tools\build.ps1 -Task assembleDebug
#   pwsh -File tools\build.ps1 -Task assembleRelease
#   pwsh -File tools\build.ps1 -Task lintRelease
#   pwsh -File tools\build.ps1 -Task "assembleDebug lintRelease"     # 多个任务空格分隔
#
# 为什么要固定 JDK 与 GRADLE_USER_HOME：
#   · 离线缓存放在仓库下的 .gradle-dist（机器上没有全局 gradle 缓存）；
#   · JDK 必须 17（AGP 要求），机器上还装着别的版本。
param(
    [string]$Task = 'assembleDebug',
    [switch]$NoOffline
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$env:JAVA_HOME = 'C:\Program Files\Microsoft\jdk-17.0.13.11-hotspot'
$env:GRADLE_USER_HOME = Join-Path $root '.gradle-dist'

if (-not (Test-Path (Join-Path $env:JAVA_HOME 'bin\javac.exe'))) {
    throw "找不到 JDK17：$env:JAVA_HOME（交接文档第 3 节里有路径）"
}
if (-not (Test-Path $env:GRADLE_USER_HOME)) {
    throw "找不到 gradle 离线缓存：$env:GRADLE_USER_HOME"
}

$gradleArgs = @()
if (-not $NoOffline) { $gradleArgs += '--offline' }
$gradleArgs += ($Task -split '\s+' | Where-Object { $_ })

Write-Host "── gradlew $($gradleArgs -join ' ') ──"
$work = Join-Path $root 'DshMobile'
$log = Join-Path $work 'build\gradle-build.log'
New-Item -ItemType Directory (Split-Path $log -Parent) -Force | Out-Null
if (Test-Path $log) { Remove-Item $log -Force }

# ⚠️ 四个坑，全是实测踩出来的：
#  1) 变量别叫 $args / $input —— 它们是 PowerShell 的自动变量；
#  2) 绝对不要用 `& gradlew ... | Out-File` 或 `| Out-String`：gradle **daemon**
#     会继承 stdout 句柄并一直持有，PowerShell 读不到 EOF，命令与后台任务就永远
#     挂在"运行中"（产物其实早就出来了 —— 我被这个骗过两次，以为构建失败）；
#  3) 所以改用 Start-Process + -RedirectStandardOutput；
#  4) **不能无限等这个进程**：gradle daemon 是独立长驻进程，某些情况下
#     cmd → gradlew → java 这条链迟迟不返回，而构建其实早就成功了
#     （日志里已经写着 BUILD SUCCESSFUL、APK 时间戳也变了）。已被骗过三次。
#     所以最多等 5 分钟，超时就看日志 —— **真正的判据是产物，不是进程退没退**。
$p = Start-Process -FilePath 'cmd.exe' `
    -ArgumentList (@('/c', 'gradlew.bat') + $gradleArgs) `
    -WorkingDirectory $work -NoNewWindow -PassThru `
    -RedirectStandardOutput $log -RedirectStandardError "$log.err"
$finished = $p.WaitForExit(5 * 60 * 1000)
$code = if ($finished) { $p.ExitCode } else { 99 }   # 99 = "没退出"，下面按日志判定
if (Test-Path "$log.err") { Get-Content "$log.err" -Encoding UTF8 | Add-Content $log -Encoding UTF8 }

if (-not $finished) {
    $logText = if (Test-Path $log) { Get-Content $log -Raw -Encoding UTF8 } else { '' }
    if ($logText -match 'BUILD SUCCESSFUL') {
        Write-Host '⚠️ gradle 进程没有退出，但日志里是 BUILD SUCCESSFUL —— 按成功处理（产物已生成）'
        $code = 0
    }
}

if (Test-Path $log) {
    Write-Host '── gradle 输出尾部 ──'
    Get-Content $log -Tail 25 -Encoding UTF8 | ForEach-Object { Write-Host $_ }
    Write-Host "（完整日志：$log）"
}
Write-Host "退出码 = $code"
if ($code -ne 0) { exit $code }
