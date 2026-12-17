SmithBot + Tailscale
1. Install Tailscale on laptop AND phone, same account. Admin console: enable MagicDNS + HTTPS certificates + Funnel.
2. Laptop: set env vars and run  python server.py  (see top of server.py), then:
     tailscale funnel --bg 8000
     tailscale serve --bg --https=8443 8001
3. Twilio number webhook (Voice, HTTP POST): https://LAPTOP.TAILNET.ts.net/voice
4. Phone app > Setup > Server URL: https://LAPTOP.TAILNET.ts.net:8443  + your SMITH_TOKEN.
5. Build APK via GitHub Actions (.github/workflows/build.yml).
