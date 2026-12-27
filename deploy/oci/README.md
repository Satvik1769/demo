# Deploy on Oracle Cloud (one VM)

## 1. Create the VM

- Compute > Instances: Ubuntu image, with your SSH public key and a public IP.
- In the subnet's security list, allow inbound TCP 8080, or 80 and 443 for HTTPS.

## 2. Install Docker

    ssh ubuntu@<public-ip>
    curl -fsSL https://get.docker.com | sudo sh
    sudo usermod -aG docker $USER    # then log in again

## 3. Configure

    git clone https://github.com/Satvik1769/demo.git tomato && cd tomato
    cp deploy/oci/env.example .env && chmod 600 .env
    nano .env

## 4. Start

    docker compose -f docker-compose.yml -f docker-compose.oci.yml up -d --build

With a domain pointing at the VM, set `SITE_DOMAIN` and `APP_BIND=127.0.0.1` in `.env` and add
`--profile https` before `up`. Without HTTPS, passwords and tokens travel unencrypted.

## 5. Check

    curl http://localhost:8080/health

API docs: `http://<public-ip>:8080/docs`, or `https://<domain>/docs`.

If the VM answers locally but not from outside, check the security list and the VM's own firewall.

## Update

    git pull && docker compose -f docker-compose.yml -f docker-compose.oci.yml up -d --build

Add `--profile https` again if you use it.
