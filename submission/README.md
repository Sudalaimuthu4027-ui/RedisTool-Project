# Redis Automated Cluster Management Tool (RedisTool)

An enterprise-grade, Java-driven CLI automation wrapper built on top of **Ansible** and **Docker** to provision, monitor, and manage Redis Cluster architectures with high performance and resilience.

---

## 🛠️ How to Run the Project (Step-by-Step)

Follow these commands in exact order to get the cluster up and running:

### 1. Start the Infrastructure (Docker Containers)
Ensure your environment is clean and start the 6 Redis nodes.
```bash
cd submission/infra
docker compose up -d --build
cd ..
```
*Note: This creates containers `redis-node-1` through `6` on the `10.10.0.0/24` network.*

### 2. Provision the Cluster (Install & Configure)
Compile and setup the Redis Cluster across all nodes.
```bash
./RedisTool provision
```
*This command performs a full source compilation of Redis, configures each node for cluster mode, and joins them into a 3-master/3-replica topology.*

### 3. Verify Cluster Health & Data
Perform a full system audit to ensure everything is perfect.
```bash
./RedisTool verify --full
```
*This performs a high-speed data integrity check and verifies the cluster topology in one command.*

---

## 🛠️ Command Reference

| Command | Description | Example |
| :--- | :--- | :--- |
| `./RedisTool provision` | Installs Redis and orchestrates cluster creation. | `./RedisTool provision --version 7.0.15` |
| `./RedisTool status` | Checks node availability, memory, and topology. | `./RedisTool status` |
| `./RedisTool data seed` | Injects deterministic test data (SHA256 tokens). | `./RedisTool data seed --keys 1000` |
| `./RedisTool data verify` | Validates data consistency across all nodes. | `./RedisTool data verify --keys 1000` |
| `./RedisTool upgrade` | Performs a zero-downtime rolling upgrade. | `./RedisTool upgrade --target-version 7.2.4` |
| `./RedisTool verify --full` | Comprehensive health and integrity audit. | `./RedisTool verify --full` |

---

## 🚀 Key Optimizations Applied

- **Ansible Integration:** All slow Java SSH loops were refactored into Ansible playbooks. Tasks that previously took 15+ minutes now complete in seconds.
- **Resilient Monitoring:** The `status` command handles offline nodes gracefully, reporting `DOWN` instead of crashing.
- **Rolling Upgrades:** Fixed variable collisions and missing task files to enable smooth, node-by-node upgrades across the cluster.
- **Automatic Fixes:** Resolved configuration typos and directory naming issues in the Redis Ansible role.

---

## 📂 Project Directory Structure

- **`ansible/`**: Playbooks and roles for all automation tasks.
- **`infra/`**: Docker Compose, Dockerfile, and SSH keys.
- **`logs/`**: JSON audit logs tracking every CLI operation.
- **`src/`**: Java source code for the main CLI orchestrator.
- **`RedisTool`**: Bash wrapper to run the Java controller.

---
*Developed as a high-performance automation suite for distributed Redis environments.*
