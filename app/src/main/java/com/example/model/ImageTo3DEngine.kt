package com.example.model

enum class EngineRuntimeType {
    ON_DEVICE_INSTANT,
    CLOUD_OPEN_SOURCE
}

data class ImageTo3DEngine(
    val id: String,
    val name: String,
    val provider: String,
    val license: String,
    val runtimeType: EngineRuntimeType,
    val speedLabel: String,
    val badge: String,
    val description: String,
    val hfSpaceId: String? = null,
    val apiEndpointName: String? = null,
    val guaranteedOffline: Boolean = false
)

object OpenSource3DEngines {
    val all: List<ImageTo3DEngine> = listOf(
        // --- ON-DEVICE INSTANT OPEN-SOURCE ENGINES (100% GUARANTEED & ULTRA FAST) ---
        ImageTo3DEngine(
            id = "autorig_humanoid",
            name = "AutoRig Humanoid v2",
            provider = "OpenRig Algorithmic",
            license = "MIT • On-Device",
            runtimeType = EngineRuntimeType.ON_DEVICE_INSTANT,
            speedLabel = "~0.12s",
            badge = "FASTEST + FULL RIG",
            description = "Extracts character palette, silhouette & proportions directly into an 18-joint rigged 3D character ready for all 36+ moves.",
            guaranteedOffline = true
        ),
        ImageTo3DEngine(
            id = "depth_relief_3d",
            name = "DepthRelief 2.5D→3D",
            provider = "Sobel-Bilateral Mesh",
            license = "Apache 2.0 • On-Device",
            runtimeType = EngineRuntimeType.ON_DEVICE_INSTANT,
            speedLabel = "~0.18s",
            badge = "TRUE PHOTO MESH",
            description = "Reconstructs a watertight front/back 3D relief sculpture with per-pixel photo RGB colors and flexible squash/pivot rigging.",
            guaranteedOffline = true
        ),
        ImageTo3DEngine(
            id = "voxel_craft_3d",
            name = "VoxelCraft 3D",
            provider = "Spatial Quantizer",
            license = "MIT • On-Device",
            runtimeType = EngineRuntimeType.ON_DEVICE_INSTANT,
            speedLabel = "~0.14s",
            badge = "VOXEL + RIGGED",
            description = "Converts your photo into a volumetric 3D voxel figurine split into articulated limbs so every dance & combat move works.",
            guaranteedOffline = true
        ),
        ImageTo3DEngine(
            id = "facet_lowpoly_3d",
            name = "FacetMesh Low-Poly",
            provider = "Planar Triangulator",
            license = "BSD-3 • On-Device",
            runtimeType = EngineRuntimeType.ON_DEVICE_INSTANT,
            speedLabel = "~0.15s",
            badge = "STYLIZED POLYS",
            description = "Generates crisp faceted low-poly geometry with bold geometric shading and full skeletal articulation.",
            guaranteedOffline = true
        ),

        // --- CLOUD OPEN-SOURCE IMAGE-TO-3D MODELS (HUGGING FACE GRADIO + AUTO FALLBACK) ---
        ImageTo3DEngine(
            id = "triposr_hf",
            name = "TripoSR",
            provider = "Stability AI × VAST",
            license = "MIT • HF Space",
            runtimeType = EngineRuntimeType.CLOUD_OPEN_SOURCE,
            speedLabel = "~3–6s",
            badge = "CLOUD FAST",
            description = "Fast feed-forward 3D reconstruction from a single image via Stability AI's open-source TripoSR Gradio endpoint (auto-rigs locally if queue is busy).",
            hfSpaceId = "stabilityai/TripoSR",
            apiEndpointName = "run"
        ),
        ImageTo3DEngine(
            id = "instantmesh_hf",
            name = "InstantMesh",
            provider = "TencentARC",
            license = "Apache 2.0 • HF Space",
            runtimeType = EngineRuntimeType.CLOUD_OPEN_SOURCE,
            speedLabel = "~10–18s",
            badge = "MULTI-VIEW",
            description = "Sparse-view large reconstruction model producing clean textured OBJ/GLB meshes from single character photos.",
            hfSpaceId = "TencentARC/InstantMesh",
            apiEndpointName = "make3d"
        ),
        ImageTo3DEngine(
            id = "hunyuan3d_hf",
            name = "Hunyuan3D-2 Turbo",
            provider = "Tencent Open Source",
            license = "Open License • HF Space",
            runtimeType = EngineRuntimeType.CLOUD_OPEN_SOURCE,
            speedLabel = "~12–22s",
            badge = "HIGH DETAIL",
            description = "Next-gen open-source 3D diffusion + texture synthesis via Hugging Face Gradio API with automatic local rig fallback.",
            hfSpaceId = "tencent/Hunyuan3D-2",
            apiEndpointName = "shape_generation"
        ),
        ImageTo3DEngine(
            id = "trellis_hf",
            name = "TRELLIS",
            provider = "Microsoft Research",
            license = "MIT • HF Space",
            runtimeType = EngineRuntimeType.CLOUD_OPEN_SOURCE,
            speedLabel = "~14–25s",
            badge = "SLAT 3D",
            description = "Structured 3D Latents model for high-fidelity 3D character assets from reference portraits.",
            hfSpaceId = "microsoft/TRELLIS",
            apiEndpointName = "image_to_3d"
        ),
        ImageTo3DEngine(
            id = "wonder3d_hf",
            name = "Wonder3D",
            provider = "xxlong0 Open Source",
            license = "MIT • HF Space",
            runtimeType = EngineRuntimeType.CLOUD_OPEN_SOURCE,
            speedLabel = "~15s",
            badge = "NORMAL + MESH",
            description = "Cross-domain multi-view normal & color diffusion for 3D character reconstruction.",
            hfSpaceId = "flamehaze1115/Wonder3D",
            apiEndpointName = "run_mvdiffusion"
        ),
        ImageTo3DEngine(
            id = "shape_e_hf",
            name = "Shap-E",
            provider = "OpenAI Open Source",
            license = "MIT • HF Space",
            runtimeType = EngineRuntimeType.CLOUD_OPEN_SOURCE,
            speedLabel = "~6–12s",
            badge = "IMPLICIT 3D",
            description = "OpenAI's open-source implicit 3D conditional diffusion model via Hugging Face Gradio inference.",
            hfSpaceId = "hysts/Shap-E",
            apiEndpointName = "image-to-3d"
        )
    )

    fun findById(id: String): ImageTo3DEngine =
        all.firstOrNull { it.id == id } ?: all.first()
}
