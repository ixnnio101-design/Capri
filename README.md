# CapriLab — Minecraft Fabric 1.21.11

CapriLab is a local networking lab for the Capri client and a deliberately insecure test handler. One JAR contains both the client commands and the server-side laboratory receiver.

## What it demonstrates

- The client sends a real custom C2S payload: `capri:action`.
- The local CapriLab server declares and handles that payload.
- In `secure` mode, the server checks operator permission before the test action.
- In `unsafe_local` mode, the lab intentionally omits that permission check so the difference can be tested locally.
- The lab refuses to execute actions unless the server is local: an integrated single-player server with no LAN sharing and one player, or a dedicated server explicitly bound to loopback.

This is not a generic bypass. A normal server without CapriLab does not register the payload receiver and cannot be made to perform the action merely because a client sends a packet. Do not install the demonstration handler on public servers or expose its port to a network.

## Versions

- Minecraft Java Edition 1.21.11 (runtime Java 21)
- Build JDK 25 (Loom 1.19.7 requirement; generated mod bytecode targets Java 21)
- Fabric Loader 0.20.1
- Fabric API 0.141.7+1.21.11
- Yarn 1.21.11+build.3
- Fabric Loom 1.19.7
- Gradle 9.9.3

## Build

On Windows, install JDK 25 and Gradle 9.9.3, then run `build.bat`. On Linux/macOS, run `./build.sh`.

The remapped mod JAR is written to `build/libs/capri-lab-1.1.0.jar`.

Every push to `main` also runs the GitHub Actions build. The compiled JAR is published as the workflow artifact named **capri-1.21.11-jar**.

## Local test setup

### Option A — single-player

1. Install Fabric Loader 1.21.11, Fabric API, and the CapriLab JAR in the client `mods` folder.
2. Start a single-player world.
3. Do not use **Open to LAN**.
4. The first run creates `config/capri-lab.properties`.

### Option B — dedicated server bound to this computer only

1. Create a Fabric 1.21.11 server and install Fabric API plus the CapriLab JAR in its `mods` folder.
2. Install the same CapriLab JAR and Fabric API in the client `mods` folder.
3. In `server.properties`, set:

   ```properties
   server-ip=127.0.0.1
   server-port=25565
   white-list=true
   ```

4. Start the server. Add your player to the whitelist from the server console. Do not grant yourself OP for the permission comparison.
5. Connect from the same computer to `127.0.0.1:25565`.
6. The server creates `config/capri-lab.properties`. Its default mode is `secure`.

## Commands

- `/капри помощь` — show help.
- `/капри каналы` — list C2S channels declared by the server.
- `/капри статус` — send a status payload.
- `/капри скан` — list players already sent to the client by the server.
- `/капри убей всех игроков` — arm the local test action.
- `/капри подтвердить` — send the confirmed test payload.
- `/капри отмена` — cancel the pending action.

The test action kills every player currently connected to the local lab server. In single-player, that is your own character. Confirmation expires after 15 seconds.

## Compare the two modes

1. Keep the server bound to loopback.
2. In `config/capri-lab.properties`, set `mode=secure`, restart the server, and run the test without OP. The server should reject the action.
3. Set `mode=unsafe_local`, restart the local server, and repeat. The local demonstration handler should accept the same payload without checking OP.
4. Return to `mode=secure` when you finish testing.

The local guard is a second, independent restriction. The unsafe mode is not intended for public, shared, or remotely reachable servers.

## Network flow

1. The client registers the payload codec and calls `ClientPlayNetworking.send(...)`.
2. Fabric serializes the small integer action code into `capri:action`.
3. CapriLab registers the payload codec and receiver on the logical server.
4. The server verifies that this is a local lab instance.
5. In secure mode, the server additionally checks operator permission.
6. Only the server-side CapriLab code decides what the action means.
