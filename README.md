# Me See Free

## Family-friendly uncensored internet

Be ahead of upcoming regulation blocking VPN usage in the European Union, by scanning a QR code with your phone.

<img src="docs/screenshot-scan.jpg" width="360" alt="Me See Free portal page with a QR code to scan and links to the phone apps"/>

Me See Free is your own private VPN, completely under your control.

China's Great Firewall is 30 years ahead of the European Union at blocking the internet — and it still can't stop people reaching the open internet. Every time regulators block a way to access the internet, people find a new way.

Europe is following the same playbook. The UK's Online Safety Act already restricts access by identity and location, and the European Union is moving toward similar rules. And that is only the first step: specific sites are blocked first to "protect the children", then internet providers are pressured into blocking the VPNs people use to get around that.

- **Easy access** — Install a VPN app on your phone and scan the QR code — you're connected. No settings to type in.
- **Family Friendly** — When VPNs get blocked, people move to Tor — already happening in the UK. Tor also carries a lot of illegal activity alongside it. Me See Free also is not using Tor, on a server only you control.
- **Battle-hardened** — China's Great Firewall is 30 years ahead of the European Union on this, but still can't stop Me See Free as of 2026 — you're ahead of anything regulators in Europe have even tried yet.
- **Skip the age verification checks** — France and the UK now require age verification just to open many websites. Me See Free bypasses this, by moving your internet access from your home to an uncensored location.
- **Remove dependency on VPN** — As people will start VPNs to bypass age verification, regulators will push to internet providers to block VPNs. Me See Free is made to bypass these blocks by disguising the connection to your VPN as normal internet traffic, making it hard to detect by the deep packet inspection used by internet providers and regulators.

## How it works

The latest Chinese anti-censorship technology uses **REALITY**. REALITY disguises your connection as an ordinary visit to a trusted site (e.g. the regulator's own servers), indistinguishable from millions of other people visiting that same site. There's nothing fake to notice and no unusual pattern to flag — which is why it holds up where earlier VPN protocols get detected and blocked. As of 2026, REALITY still works in China. You never actually connect to or use the camouflage domain — it's disguise only, not a real destination for your traffic.

Me See Free runs a private VLESS+REALITY proxy on a server you control, disguising your connection as an ordinary visit to a trusted website so it can't be detected or blocked. The portal generates a unique identity and keypair on first start and gives you a ready-to-scan QR code and connection link — no manual networking configuration required.

Your device connects to your own server on port 443 — the same port every HTTPS website uses. REALITY makes that connection indistinguishable from an ordinary visit to a real, trusted site: no fake certificate, no unusual pattern, nothing to fingerprint. Only someone holding your private key can actually reach the proxy hiding behind that disguise.

<img src="docs/screenshot-connection-info.jpg" width="480" alt="Portal connection info page with example connection details and QR code"/>

*Sample screenshot with fake data — this connection will not work. Your own portal will show real, working connection details.*

## Credits

Me See Free doesn't implement a proxy protocol of its own — it's a setup and management layer around two existing open source projects:

- **[V2Ray](https://github.com/v2fly/v2ray-core)** (Project V), started in 2015 by a developer known as Victoria Raymond.
- **[Xray-core](https://github.com/XTLS/Xray-core)** (Project X), the actively maintained fork this stack actually runs, created and maintained by **RPRX** — also the author of VLESS, XTLS, and REALITY.

What Me See Free adds on top: automatic identity/keypair generation, HTTPS with Let's Encrypt, a status portal with QR code, and a 15-minute deployment — making Xray-core easy to set up and manage instead of hand-configuring it yourself.

This project is free and open source — self-hosted, no subscription, no accounts, and the code is yours to inspect.

## Installation

Setup can be done within 15 minutes.

1. **Source the VPS.** Spin up a small cloud server at a provider of your choice (e.g. Vultr, DigitalOcean), in a jurisdiction without internet censorship. The cheapest tier is enough.

2. **Test the ping.** Before doing anything else, go back to your home connection, switch off any VPN, and ping the VPS's IP address:
   ```
   ping <VPS_IP>
   ```
   If the ping fails or times out, your internet provider is likely already blocking that IP range. Go back to your provider, request a new IP (or destroy and recreate the VPS), and test again. If it keeps failing, try a different provider or region entirely. Don't proceed to the next step until this succeeds.

3. **Install Docker** on the VPS, in one go with Docker's official install script:
   ```
   curl -fsSL https://get.docker.com | sh
   ```

4. **Download `docker-compose.yaml`, `.env` and `tune-conntrack.sh`** into a folder on your VPS:
   ```
   curl -O https://raw.githubusercontent.com/jeltechnologies/meseefree/main/docker-compose.yaml
   curl -O https://raw.githubusercontent.com/jeltechnologies/meseefree/main/tune-conntrack.sh
   chmod +x tune-conntrack.sh
   curl -o .env https://raw.githubusercontent.com/jeltechnologies/meseefree/main/.env.example
   ```
   `.env` is the file you'll actually edit in the next step — it's gitignored so your real
   credentials never end up in any repo.

5. **Set initial portal credentials.** Open `.env` and fill in `PORTAL_USER_NAME` and `PORTAL_PASSWORD` —
   the portal refuses to show your connection details until both are set. These are only used for your
   very first sign-in: the portal then asks you to choose your own username and password, stores the
   password as a salted hash (never in plain text), and ignores the `.env` values from then on.

6. **(Recommended) Use your own domain.** Set the DNS A record of a domain you own to your VPS's IP
   address, without a proxy or CDN in between, and fill it in as `DOMAIN` in `.env`. You get:
   - **The best disguise.** Your connection looks like a visit to a small welcome page on your own
     domain, which really does belong to your server.
   - **A trusted certificate**, requested and renewed automatically. This needs port 80 to be reachable.
     It can take a few minutes after the first start; until then the browser shows a warning.

   The first start checks that the domain points to your VPS and stops if it doesn't. Run
   `docker compose logs scanner` to see what to correct.

   Without a domain everything works too, but the browser shows a certificate warning when you open the
   portal (safe to click through), and your connection is disguised as somebody else's website.

7. **Raise the connection limits.** Small VPSes allow only a few thousand tracked connections by
   default. Once that table is full, connecting becomes extremely slow until you restart the stack.
   Run this once; it only changes settings that aren't configured yet and survives reboots:
   ```
   sudo ./tune-conntrack.sh
   ```

8. **Run it:**
   ```
   docker compose up -d
   ```
   On first start, the stack automatically generates a unique client identity, REALITY keypair, and
   TLS certificate — no manual configuration required beyond the portal credentials above.

   The first start takes a few minutes longer, because it looks for websites near your server that your
   connection can be disguised as. To do so it makes one ordinary HTTPS connection to each of the 512
   nearest addresses, once. Some hosting providers don't allow scanning, however small; if yours
   doesn't, set `SNI_DOMAIN` in `.env` to a website of your choice first and the scan is skipped.

9. **Open the portal** at `https://<DOMAIN or VPS_IP>:16810`. Log in with the credentials from
   step 5, then choose your own username and password.

10. **Restore to "factory settings".** Forgot your login? Delete `data/tls/portal-credentials.properties`
   and run `docker compose restart portal`. You can then log in with the credentials in `.env` again and
   choose a new username and password.

   To start completely fresh, stop the stack, delete the `data` folder and start it again:
   ```
   docker compose down
   sudo rm -rf data
   docker compose up -d
   ```
   This creates new connection details, so every client must scan the new QR code (or import the new
   link) to connect again.

## Changing the camouflage website

In the portal, open **Camouflage website** to see which website your connection is disguised as and
to choose another:

1. **Your own domain** (偷自己, "steal oneself"): the `DOMAIN` from `.env`. Recommended. To show your own
   page instead of the default welcome page, put an `index.html` in `data/website` and run
   `docker compose restart website`. A page of your own is also harder to recognize, because the
   default one is the same for everybody.
2. **Niche domains nearby** (偷邻居, "steal neighbors"): lesser-known websites found near your server.
3. **A different domain** that you enter yourself.

The portal checks that the new one is suitable before using it.

Leave **Keep existing devices working** on and nobody has to do anything: your server accepts both
the old and the new website. Once every device has scanned the new QR code, you can remove the old one.
An old website that gets blocked or goes offline stops working for the devices that still use it.

**Already running an older version?** Yours is probably disguised as `swcdn.apple.com`, which Xray now
warns about. Download the new `docker-compose.yaml` (step 4), optionally set `DOMAIN` (step 6), then
update and look for better websites:
```
docker compose pull
docker compose run --rm scanner --force
docker compose up -d
```
Then choose one on the **Camouflage website** page. Nothing changes until you do.
