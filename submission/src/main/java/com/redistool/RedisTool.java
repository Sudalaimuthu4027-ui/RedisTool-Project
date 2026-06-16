
package com.redistool;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

public class RedisTool {

    private static final String LOG_FILE = "logs/operation_history.json";

    public static void main(String[] args) {
        if (args.length == 0 || "--help".equals(args[0]) || "-h".equals(args[0])) {
            printUsage();
            System.exit(0);
        }

        String command = args[0];
        String[] cmdArgs = Arrays.copyOfRange(args, 1, args.length);

        switch (command) {
            case "provision":
                handleProvision(cmdArgs);
                break;
            case "status":
                handleStatus();
                break;
            case "data":
                handleData(cmdArgs);
                break;
            case "upgrade":
                handleUpgrade(cmdArgs);
                break;
            case "verify":
                handleVerify(cmdArgs);
                break;
            default:
                System.err.println("Unknown command: " + command);
                printUsage();
                System.exit(1);
        }
    }

    private static void printUsage() {
        System.out.println("Usage: ./RedisTool <command> [options]");
        System.out.println("Commands:");
        System.out.println("  provision [--version <v>]    Provision cluster");
        System.out.println("  status                       Check cluster status");
        System.out.println("  data <seed|verify> [--keys <n>] Manage data");
        System.out.println("  upgrade --target-version <v> Rolling upgrade");
        System.out.println("  verify --full                Full health check");
    }

    private static void writeLog(String action, String status, Map<String, String> details) {
        new File("logs").mkdirs();
        StringBuilder sb = new StringBuilder();
        sb.append("{");
        sb.append("\"timestamp\":\"").append(Instant.now().toString()).append("\",");
        sb.append("\"action\":\"").append(action).append("\",");
        sb.append("\"status\":\"").append(status).append("\",");
        sb.append("\"details\":{");
        if (details != null) {
            int i = 0;
            for (Map.Entry<String, String> entry : details.entrySet()) {
                sb.append("\"").append(entry.getKey()).append("\":\"").append(entry.getValue()).append("\"");
                if (++i < details.size()) sb.append(",");
            }
        }
        sb.append("}}");
        try (FileWriter fw = new FileWriter(LOG_FILE, true)) {
            fw.write(sb.toString() + "\n");
        } catch (IOException e) {
            System.err.println("[-] Logging failure: " + e.getMessage());
        }
    }

    private static void runPrerequisiteCheck() {
        System.out.println("[*] Running infrastructure and dependency validation checks...");
        boolean runtimeFound = false;
        for (String engine : new String[]{"podman", "docker"}) {
            try {
                Process p = new ProcessBuilder(engine, "--version").start();
                if (p.waitFor() == 0) {
                    System.out.println(" ✓ " + engine + " found");
                    runtimeFound = true;
                    break;
                }
            } catch (Exception ignored) {}
        }
        if (!runtimeFound) {
            System.err.println(" ✗ Container runtime not found");
            System.exit(1);
        }
        try {
            Process p = new ProcessBuilder("ansible-playbook", "--version").start();
            if (p.waitFor() == 0) {
                System.out.println(" ✓ Ansible found");
            } else {
                throw new Exception();
            }
        } catch (Exception e) {
            System.err.println(" ✗ Ansible not found");
            System.exit(1);
        }
        System.out.println("Proceeding...\n----------------------------------------");
    }

    private static int executePlaybook(String playbookPath, String extraVarsJson) {
        List<String> cmd = new ArrayList<>(Arrays.asList("ansible-playbook", "-i", "ansible/inventory/hosts.ini", playbookPath));
        if (extraVarsJson != null) {
            cmd.add("--extra-vars");
            cmd.add(extraVarsJson);
        }
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.environment().put("ANSIBLE_CONFIG", "ansible.cfg");
            return pb.inheritIO().start().waitFor();
        } catch (Exception e) {
            return 1;
        }
    }

    private static void handleProvision(String[] args) {
        runPrerequisiteCheck();
        String version = "7.0.15";
        for (int i = 0; i < args.length; i++) {
            if ("--version".equals(args[i]) && i + 1 < args.length) version = args[i+1];
        }
        int rc = executePlaybook("ansible/playbooks/provision.yml", "{\"redis_version\":\"" + version + "\"}");
        writeLog("provision", rc == 0 ? "SUCCESS" : "FAILED", null);
        System.exit(rc);
    }

    private static void handleStatus() {
        runPrerequisiteCheck();
        System.exit(executePlaybook("ansible/playbooks/status.yml", null));
    }

    private static void handleData(String[] args) {
        if (args.length < 1) { System.exit(1); }
        runPrerequisiteCheck();
        String action = args[0];
        int keys = 1000;
        for (int i = 0; i < args.length; i++) {
            if ("--keys".equals(args[i]) && i + 1 < args.length) {
                try {
                    keys = Integer.parseInt(args[i+1]);
                } catch (NumberFormatException e) {
                    System.err.println("Invalid keys count: " + args[i+1]);
                }
            }
        }
        
        System.out.println("[*] Orchestrating data " + action + " for " + keys + " keys via Ansible...");
        String extraVars = "{\"op_action\":\"" + action + "\", \"keys_count\":" + keys + "}";
        int rc = executePlaybook("ansible/playbooks/data.yml", extraVars);
        
        writeLog("data-" + action, rc == 0 ? "SUCCESS" : "FAILED", null);
        System.exit(rc);
    }

    private static void runSeed(int keysCount) {
        System.out.println("[*] Deploying " + keysCount + " tokens...");
        int success = 0, failures = 0;
        for (int i = 1; i <= keysCount; i++) {
            String key = String.format("key:%04d", i);
            String val = sha256(key);
            String ip = "10.10.0." + (11 + (i % 3));
            if (redisSet(ip, key, val)) success++; else failures++;
        }
        System.out.println("\n[+] Success: " + success + ", Failed: " + failures);
        Map<String, String> details = new HashMap<>();
        details.put("success", String.valueOf(success));
        details.put("failed", String.valueOf(failures));
        writeLog("data-seed", failures == 0 ? "SUCCESS" : "PARTIAL_FAILURE", details);
    }

    private static boolean runVerify(int keysCount) {
        System.out.println("[*] Verifying " + keysCount + " tokens...");
        int passed = 0, mismatched = 0, missing = 0;
        for (int i = 1; i <= keysCount; i++) {
            String key = String.format("key:%04d", i);
            String expected = sha256(key);
            String ip = "10.10.0." + (11 + (i % 3));
            String actual = redisGet(ip, key);
            if (actual != null && actual.equals(expected)) passed++;
            else if (actual == null || actual.equals("nil")) missing++;
            else mismatched++;
        }
        System.out.println("\n[+] Passed: " + passed + ", Missing: " + missing + ", Mismatched: " + mismatched);
        return passed == keysCount;
    }

    private static boolean redisSet(String ip, String key, String val) {
        try {
            Process p = new ProcessBuilder("ssh", "-i", "infra/id_rsa", "-o", "StrictHostKeyChecking=no", "root@" + ip, "/usr/local/bin/redis-cli -p 6379 -c SET " + key + " " + val).start();
            StringBuilder output = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) {
                    output.append(line).append("\n");
                }
            }
            return p.waitFor() == 0 && output.toString().contains("OK");
        } catch (Exception e) { return false; }
    }

    private static String redisGet(String ip, String key) {
        try {
            Process p = new ProcessBuilder("ssh", "-i", "infra/id_rsa", "-o", "StrictHostKeyChecking=no", "root@" + ip, "/usr/local/bin/redis-cli -p 6379 -c GET " + key).start();
            StringBuilder output = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) {
                    output.append(line).append("\n");
                }
            }
            if (p.waitFor() != 0) return null;
            String out = output.toString().trim();
            if (out.isEmpty()) return null;
            // If there's a redirection, the actual value will be on a later line
            String[] lines = out.split("\n");
            for (String line : lines) {
                line = line.trim();
                if (!line.startsWith("-> Redirected") && !line.isEmpty()) {
                    return line;
                }
            }
            return null;
        } catch (Exception e) { return null; }
    }

    private static String sha256(String base) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(base.getBytes(StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (Exception ex) { throw new RuntimeException(ex); }
    }

    private static void handleUpgrade(String[] args) {
        runPrerequisiteCheck();
        String target = null;
        for (int i = 0; i < args.length; i++) {
            if ("--target-version".equals(args[i]) && i + 1 < args.length) target = args[i+1];
        }
        if (target == null) { System.err.println("Missing --target-version"); System.exit(1); }
        
        System.out.println("[*] Running baseline data verification via Ansible...");
        String verifyVars = "{\"op_action\":\"verify\", \"keys_count\":1000}";
        if (executePlaybook("ansible/playbooks/data.yml", verifyVars) != 0) {
            System.err.println("Baseline check failed");
            System.exit(1);
        }

        int rc = executePlaybook("ansible/playbooks/upgrade.yml", "{\"target_version\":\"" + target + "\"}");
        
        if (rc == 0) {
            System.out.println("[*] Running post-upgrade data verification via Ansible...");
            if (executePlaybook("ansible/playbooks/data.yml", verifyVars) == 0) {
                System.out.println("Upgrade success");
                writeLog("upgrade", "SUCCESS", null);
                System.exit(0);
            }
        }
        
        System.err.println("Upgrade or verification failed");
        writeLog("upgrade", "FAILED", null);
        System.exit(1);
    }

    private static void handleVerify(String[] args) {
        runPrerequisiteCheck();
        boolean full = false;
        for (String arg : args) if ("--full".equals(arg)) full = true;
        if (full) {
            System.out.println("[*] Running full cluster health and data integrity audit...");
            
            // 1. Data Verification via Ansible
            System.out.println("[*] Step 1: Data Integrity Check...");
            String verifyVars = "{\"op_action\":\"verify\", \"keys_count\":1000}";
            int dataRc = executePlaybook("ansible/playbooks/data.yml", verifyVars);
            
            // 2. Cluster Status via Ansible
            System.out.println("[*] Step 2: Cluster Topology and Resource Audit...");
            int statusRc = executePlaybook("ansible/playbooks/status.yml", null);
            
            boolean overallPass = (dataRc == 0 && statusRc == 0);
            System.out.println("\n----------------------------------------");
            System.out.println("OVERALL SYSTEM AUDIT: " + (overallPass ? "PASS" : "FAIL"));
            
            writeLog("full-verify", overallPass ? "PASS" : "FAIL", null);
            System.exit(overallPass ? 0 : 1);
        } else {
            System.out.println("Usage: ./RedisTool verify --full");
        }
    }
}
