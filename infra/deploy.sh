#!/usr/bin/env bash
# Sets up or updates the public server. Run on the server, as a user with sudo and docker:
#   infra/deploy.sh your.domain.example
# The domain's A record must already point at this server. Safe to run again.
# Running it accepts the Let's Encrypt terms of service.
set -euo pipefail
cd "$(dirname "$0")/.."
domain=${1:?usage: infra/deploy.sh DOMAIN}
public_ip=$(curl -fsS https://checkip.amazonaws.com)
private_ip=$(hostname -I | awk '{print $1}')
resolved=$(getent ahostsv4 "$domain" | awk 'NR==1 {print $1}')
[ "$resolved" = "$public_ip" ] || { echo "$domain resolves to '$resolved', not to $public_ip" >&2; exit 1; }

# Secrets stay in .env.production on this server; .env points at it for the other scripts.
[ -e .env.production ] || { bash infra/make-env.sh --demo; mv .env .env.production; }
ln -sfn .env.production .env
set_env() { sed -i "/^$1=/d" .env.production; echo "$1=$2" >> .env.production; }
set_env PUBLIC_URL "https://$domain"
set_env DOMAIN "$domain"
set_env PUBLIC_IP "$public_ip"
set_env PRIVATE_IP "$private_ip"
set_env TURN_URLS "turn:$domain:3478?transport=udp,turn:$domain:3478?transport=tcp,turns:$domain:5349?transport=tcp"
set_env SEED_USERS_ENABLED true
set_env SMOKE_CLIENT_ENABLED false

sudo ufw allow 22,80,443,5349,3478/tcp >/dev/null
sudo ufw allow 3478/udp >/dev/null
sudo ufw allow 49152:65535/udp >/dev/null
sudo ufw --force enable >/dev/null

mkdir -p certs acme
# Copies the certificate where nginx and coturn (uid 65534) can read it. Certbot runs it again on renewal.
sudo tee /usr/local/bin/telehealth-certs >/dev/null <<HOOK
#!/bin/sh
set -e
install -m 644 /etc/letsencrypt/live/$domain/fullchain.pem $PWD/certs/fullchain.pem
install -m 600 -o 65534 -g 65534 /etc/letsencrypt/live/$domain/privkey.pem $PWD/certs/privkey.pem
cd $PWD
running=\$(docker compose --env-file .env.production -f infra/compose.yml -f infra/compose.prod.yml ps -q nginx)
[ -z "\$running" ] || { docker exec \$running nginx -s reload; docker compose --env-file .env.production -f infra/compose.yml -f infra/compose.prod.yml restart coturn; }
HOOK
sudo chmod 755 /usr/local/bin/telehealth-certs
if ! sudo test -e "/etc/letsencrypt/live/$domain/fullchain.pem"; then
  sudo certbot certonly --standalone -d "$domain" --non-interactive --agree-tos --register-unsafely-without-email
fi
sudo /usr/local/bin/telehealth-certs

dc="docker compose --env-file .env.production -f infra/compose.yml -f infra/compose.prod.yml --profile monitoring"
# One image at a time: two cores and 8 GB cannot build everything at once.
COMPOSE_PARALLEL_LIMIT=1 $dc build
$dc up -d --wait --wait-timeout 900

# The first certificate used port 80 itself; renewals go through the running nginx.
sudo certbot reconfigure --cert-name "$domain" --webroot -w "$PWD/acme" --deploy-hook /usr/local/bin/telehealth-certs
{ crontab -l 2>/dev/null | grep -v infra/backup.sh || true; echo "0 2 * * * $PWD/infra/backup.sh >/dev/null"; } | crontab -
echo "Ready: https://$domain"
