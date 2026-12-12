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
    val guaranteedOffline: Boolean = false,
    val fallbackHfSpaces: List<String> = emptyList()
)

object OpenSource3DEngines {
    val all: List<ImageTo3DEngine> = listOf(
        // --- ON-DEVICE INSTANT OPEN-SOURCE ENGINES (TRUE VOLUMETRIC PHOTO-TO-3D, GUARANTEED OFFLINE) ---
        ImageTo3DEngine(
            id = "autorig_humanoid",
            name = "PhotoSculpt Rig 3D",
            provider = "OpenRig Volumetric",
            license = "MIT • On-Device",
            runtimeType = EngineRuntimeType.ON_DEVICE_INSTANT,
            speedLabel = "~0.14s",
            badge = "VOLUMETRIC RIG",
            description = "Lofts your photo into a smooth 360° volumetric 3D character with capped joints, full RGB photo detail, and 17-joint rigging for all 36+ moves.",
            guaranteedOffline = true
        ),
        ImageTo3DEngine(
            id = "depth_relief_3d",
            name = "PhotoMesh 3D HD",
            provider = "Volumetric Sculpt",
            license = "Apache 2.0 • On-Device",
            runtimeType = EngineRuntimeType.ON_DEVICE_INSTANT,
            speedLabel = "~0.15s",
            badge = "SEAMLESS 3D",
            description = "Builds a seamless watertight 3D character sculpture directly from your uploaded photo with smooth continuous motion.",
            guaranteedOffline = true
        ),
        ImageTo3DEngine(
            id = "voxel_craft_3d",
            name = "VoxelCraft 3D",
            provider = "Spatial Quantizer",
            license = "MIT • On-Device",
            runtimeType = EngineRuntimeType.ON_DEVICE_INSTANT,
            speedLabel = "~0.16s",
            badge = "3D VOXELS",
            description = "Quantizes your uploaded photo into multi-layer 3D cubic voxels split into articulated moving limbs.",
            guaranteedOffline = true
        ),
        ImageTo3DEngine(
            id = "facet_lowpoly_3d",
            name = "FacetMesh Low-Poly",
            provider = "Planar Triangulator",
            license = "BSD-3 • On-Device",
            runtimeType = EngineRuntimeType.ON_DEVICE_INSTANT,
            speedLabel = "~0.12s",
            badge = "LOW-POLY 3D",
            description = "Constructs crisp faceted low-poly 3D game geometry from your photo silhouette with full skeletal animation.",
            guaranteedOffline = true
        ),

        // --- CLOUD OPEN-SOURCE IMAGE-TO-3D MODELS (GRADIO v4/v5 SCHEMA-AUTO + AUTO-RIG + FALLBACK) ---
        ImageTo3DEngine(
            id = "triposr_hf",
            name = "TripoSR",
            provider = "Stability AI × VAST",
            license = "MIT • HF Space",
            runtimeType = EngineRuntimeType.CLOUD_OPEN_SOURCE,
            speedLabel = "~4–12s",
            badge = "CLOUD FAST",
            description = "Fast feed-forward 3D mesh reconstruction via Stability AI's TripoSR Gradio API with automatic skeletal rigging & local fallback.",
            hfSpaceId = "stabilityai/TripoSR",
            apiEndpointName = "run"
        ),
        ImageTo3DEngine(
            id = "hunyuan3d_hf",
            name = "Hunyuan3D-2 Turbo",
            provider = "Tencent Open Source",
            license = "Open License • HF Space",
            runtimeType = EngineRuntimeType.CLOUD_OPEN_SOURCE,
            speedLabel = "~15–30s",
            badge = "HIGH DETAIL",
            description = "High-detail 3D diffusion + UV texture synthesis via Tencent Hunyuan3D-2/2.1 Gradio API with auto-rigging & fallback.",
            hfSpaceId = "tencent/Hunyuan3D-2",
            apiEndpointName = "shape_generation",
            fallbackHfSpaces = listOf("tencent/Hunyuan3D-2.1")
        ),
        ImageTo3DEngine(
            id = "trellis_hf",
            name = "TRELLIS",
            provider = "Microsoft Research",
            license = "MIT • HF Space",
            runtimeType = EngineRuntimeType.CLOUD_OPEN_SOURCE,
            speedLabel = "~15–30s",
            badge = "SLAT 3D",
            description = "Structured 3D Latents model generating textured GLB meshes from character photos via TRELLIS Spaces.",
            hfSpaceId = "trellis-community/TRELLIS",
            apiEndpointName = "image_to_3d",
            fallbackHfSpaces = listOf("microsoft/TRELLIS")
        ),
        ImageTo3DEngine(
            id = "instantmesh_hf",
            name = "InstantMesh",
            provider = "TencentARC",
            license = "Apache 2.0 • HF Space",
            runtimeType = EngineRuntimeType.CLOUD_OPEN_SOURCE,
            speedLabel = "~12–25s",
            badge = "MULTI-VIEW",
            description = "Sparse-view large reconstruction model producing clean textured OBJ/GLB meshes from single character photos.",
            hfSpaceId = "TencentARC/InstantMesh",
            apiEndpointName = "make3d"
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
            speedLabel = "~8–15s",
            badge = "IMPLICIT 3D",
            description = "OpenAI's open-source implicit 3D conditional diffusion model via Hugging Face Gradio inference.",
            hfSpaceId = "hysts/Shap-E",
            apiEndpointName = "image-to-3d"
        )
    )

    fun findById(id: String): ImageTo3DEngine =
        all.firstOrNull { it.id == id } ?: all.first()
}
