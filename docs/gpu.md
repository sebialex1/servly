# GPU acceleration: notes and options

## What this phone has

Probed from a bionic userland (Termux `python` + `ctypes` on `libvulkan.so`):

- GPU: **Samsung Xclipse 920** (Exynos 2200, AMD RDNA based), Vulkan **1.3.279**, vendor `0x144d`.
- The system Vulkan loader and driver are reachable from any bionic process with the
  normal app sandbox - no root, no `/dev/kgsl-3d0` tricks.

## How Winlator Bionic does it (short version)

Winlator runs Windows/DirectX games in a glibc guest. The system Vulkan driver is a
bionic library, so the guest cannot load it directly. Winlator's **Vortek** solves
that with an IPC split:

```
game (glibc) -> DXVK -> libvulkan_vortek.so (ICD client, glibc)
             -> shared-memory ring buffer (serialized Vk calls)
             -> libvortekrenderer.so (server, bionic process)
             -> Android Vulkan loader -> system driver -> GPU
```

The client implements the Vulkan ICD interface and forwards every call over a ring
buffer; the server reconstructs the calls against the real driver, and patches what
mobile drivers lack (WSI, BCn textures, clip distances, shader fixes). The guest never
loads a bionic library - it only speaks a serialized protocol.

## Why our Alpine guest cannot just use the driver

`/system/lib64/libvulkan.so` and the vendor ICD are bionic ELF libraries. A musl
process cannot `dlopen` them (different libc, different linker). Binding `/system` into
the proot guest does not change that.

## Options for Servly

1. **Bionic guest userland** (closest to Winlator Bionic): run a Termux-style bionic
   rootfs inside the app instead of (or next to) Alpine. Then the guest linker is
   Android's own and can load `libvulkan.so` directly; `/dev` and `/vendor` bindings
   provide the device nodes and ICDs. Cost: a second rootfs, Termux-prefix path
   remapping, and a much bigger compatibility surface.
2. **Vulkan IPC proxy** (Vortek-like): keep Alpine, ship a guest ICD stub that
   serializes calls to a bionic server in the app process. Maximum compatibility,
   but it is a large native project (every Vk entry point, object tracking, memory
   import/export).
3. **Host-side GPU workloads**: keep the guest CPU-only and expose specific
   accelerated jobs from the app itself (image generation, local LLM inference with
   llama.cpp Vulkan) as MCP tools. Least ambitious, but actually useful soon.

## What is implemented today

- `gpu_info` (MCP tool + `system_info.gpu`) queries the system GLES driver from the app
  process and reports renderer, vendor and version.
- The embedded userland is bionic-based (Termux-style bootstrap under PRoot), with
  `/system`, `/vendor`, `/odm`, `/apex`, `/linkerconfig` and `/dev` bound in. Guest
  programs can therefore `dlopen` the system Vulkan loader and reach the real driver.

## Prototype result (bionic userland under PRoot)

Tested on this phone: a bionic binary (Termux `python`) running **inside a PRoot guest**
over an Alpine rootfs, with `/system`, `/vendor`, `/odm`, `/apex`, `/linkerconfig`, `/dev`
bound in, loaded the system Vulkan loader and enumerated the real GPU:

```
device: Samsung Xclipse 920   vendor: 0x144d   api: 1.3.279
```

Without `/vendor`, `/odm` and `/linkerconfig` the loader found zero devices; with them
the system driver works. This confirms option 1: a bionic guest userland can use the
phone GPU directly, which is exactly the Winlator-Bionic model.
