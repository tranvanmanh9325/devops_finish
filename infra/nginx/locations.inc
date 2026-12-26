# Routes of the application, shared by the local (HTTP) and the public (HTTPS) server.
    # Ask Docker DNS at request time, so recreated containers are found again.
    resolver 127.0.0.11 valid=10s;
    set $gateway http://gateway:8080;
    set $keycloak http://keycloak:8080;
    set $signaling http://signaling-service:8085;

    proxy_set_header Host $http_host;
    proxy_set_header X-Forwarded-Host $http_host;
    proxy_set_header X-Forwarded-Proto $scheme;
    # Overwritten, not appended: what a client sends must never end up in the audit log.
    proxy_set_header X-Forwarded-For $remote_addr;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_buffer_size 16k;
    proxy_buffers 8 16k;

    location = /ws/signaling {
        proxy_pass $signaling;
        proxy_http_version 1.1;
        proxy_set_header Upgrade $http_upgrade;
        proxy_set_header Connection "upgrade";
        proxy_set_header Host $http_host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_read_timeout 1h;
    }

    location /api/ {
        proxy_pass $gateway;
    }

    # The admin console and the master realm are not public. Administer through an SSH tunnel later.
    location ~* ^/auth/(admin|realms/master)(/|$) {
        return 404;
    }

    location /auth/ {
        # Keycloak ignores ";..." in path segments, which would slip past the block above.
        if ($uri ~ ";") {
            return 404;
        }
        proxy_pass $keycloak;
    }

    location /assets/ {
        root /usr/share/nginx/html;
        try_files $uri =404;
    }

    location / {
        root /usr/share/nginx/html;
        try_files $uri /index.html;
        # Repeated here: a location with its own add_header drops the server's. Browsers ignore it over HTTP.
        add_header Strict-Transport-Security "max-age=31536000" always;
        add_header Content-Security-Policy "default-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; media-src 'self' blob:; frame-ancestors 'none'; base-uri 'self'; form-action 'self'" always;
        add_header X-Content-Type-Options nosniff always;
        add_header Referrer-Policy no-referrer always;
        add_header Permissions-Policy "camera=(self), microphone=(self), geolocation=()" always;
    }
