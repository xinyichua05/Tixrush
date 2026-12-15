# Starts the TixRush backend on http://localhost:8080. Easiest way: run scripts\start-backend.cmd
#
# A second copy (to see several copies working together, see scripts\start-copy2.cmd):
#   start-backend.ps1 -Port 8081 -Name copy-2
#
# What it does:
#  1. Uses the portable Java 21.
#  2. Loads your secrets (Redis, RabbitMQ, Stripe, Resend) from your Windows user environment variables.
#     They are never printed. Set them once with:
#       [Environment]::SetEnvironmentVariable('NAME','value','User')
#  3. Tells Java and Maven to trust the same certificates Windows trusts (Windows-ROOT), because the
#     company network inspects HTTPS. Without this, Stripe payments fail. On a normal network it's harmless.

param(
    [int]$Port = 8080,        # each copy needs its own port
    [string]$Name = 'copy-1'  # shown in logs, in the X-Served-By header and in the seat map's Live pill
)

# SERVER_PORT, not PORT: PORT means "running on a host like Render" and switches on the production checks.
$env:SERVER_PORT = "$Port"
$env:INSTANCE_ID = $Name

$env:JAVA_HOME = "$env:USERPROFILE\tools\jdk-21"
$env:Path = "$env:JAVA_HOME\bin;$env:Path"

foreach ($n in 'REDIS_URL', 'RABBITMQ_URL', 'STRIPE_SECRET_KEY', 'STRIPE_WEBHOOK_SECRET', 'RESEND_API_KEY', 'EMAIL_FROM') {
    $v = [Environment]::GetEnvironmentVariable($n, 'User')
    if ($v) { Set-Item "env:$n" $v.Trim().Trim('"').Trim("'") }
}
if (-not $env:REDIS_URL -or -not $env:RABBITMQ_URL) {
    Write-Warning 'REDIS_URL or RABBITMQ_URL is not set, so the backend will fail to connect.'
}
if (-not $env:STRIPE_SECRET_KEY) {
    Write-Host 'No STRIPE_SECRET_KEY: payments use the instant test Pay button.'
}
if (-not $env:RESEND_API_KEY) {
    Write-Host 'No RESEND_API_KEY: emails (sign-up codes, reset links, tickets) are printed in this window.'
}

# Maven itself also downloads over HTTPS, so it gets the same trust setting (this hides the PKIX warnings).
$env:MAVEN_OPTS = '-Djavax.net.ssl.trustStoreType=Windows-ROOT'

Set-Location (Join-Path $PSScriptRoot '..\backend')
& .\mvnw.cmd spring-boot:run '-Dspring-boot.run.jvmArguments=-Djavax.net.ssl.trustStoreType=Windows-ROOT'
