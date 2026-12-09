# Servly

Your phone as a server. Servly runs a small Linux console and an MCP endpoint on the
device, so an agent on your PC can drive it over a Cloudflare tunnel or your local IP.

## What it does

- Starts an MCP server (Streamable HTTP, JSON-RPC) at `POST /mcp`, protected by a bearer key.
- Also serves an OpenAI-compatible API: `GET /v1/models`, `POST /v1/chat/completions` (bearer key required) and an open `GET /health`.
- The API key lives in the Android Keystore (`EncryptedSharedPreferences`) and is compared in constant time.
- Embedded bionic Linux userland (PRoot) with its own package manager and shell. No Termux needed.
- Local MiniCPM5-2B (Q4_K_M) through llama.cpp with Vulkan GPU offload, served on 127.0.0.1 and exposed as the `local_minicpm_chat` tool.
- Start button: tap starts the model, long-press also starts the Cloudflare tunnel; tap while running stops both, long-press restarts just the tunnel.
- Guest programs can load the phone's Vulkan/GLES drivers (bionic userland), so the GPU is usable from inside Linux.
- Tools: `run_command`, `start_process`, `stop_process`, `list_processes`, `read_file`,
  `write_file`, `list_dir`, `gpu_info`, `system_info`.
- Two access modes: **Cloudflare quick tunnel** (public URL, no account) or **local IP**.
- Landscape console: command log on the left, processes and endpoint on the right.
- Foreground service plus a partial wake lock and Wi-Fi lock: the server keeps running when backgrounded.
- Tunnel health is checked every 30 s and the endpoint is marked offline when it stops answering.
- Update tab: checks this repository's GitHub releases and installs signed APKs in place.

## Notes

- `targetSdk` is 28 on purpose: Android 10+ forbids executing files from the app's data
  directory for newer targets (W^X). The embedded Linux userland needs it, like Termux.
- The API key is generated on first launch and required for every request.
- Signed releases are built by `.github/workflows/release.yml`; the in-app updater only
  accepts builds signed with the same certificate as the installed app.

## Build

CI builds with Gradle 8.10.2, JDK 21, compileSdk 34. Locally (with an Android SDK):

```
gradle assembleRelease
```

## Roadmap

- 32k long-context mode (Flash Attention + quantized KV cache).
- More GPU tuning (gpuLayers auto-tune is a simple retry ladder today).
