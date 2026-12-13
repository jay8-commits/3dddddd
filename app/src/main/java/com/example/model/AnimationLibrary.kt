package com.example.model

enum class AnimationCategory(val label: String) {
    ALL("All (36)"),
    DANCE("Dance (8)"),
    COMBAT("Combat (8)"),
    SPORTS("Sports (6)"),
    EMOTES("Emotes (8)"),
    CINEMATIC("Cinematic (6)")
}

data class CharacterAnimation(
    val id: String,
    val name: String,
    val category: AnimationCategory,
    val durationSec: Float,
    val tag: String,
    val description: String
)

object AnimationLibrary {
    val all: List<CharacterAnimation> = listOf(
        // --- DANCE (8) ---
        CharacterAnimation("dance_hiphop", "Hip-Hop Bounce", AnimationCategory.DANCE, 1.6f, "115 BPM", "Rhythmic knee bounce with alternating arm swings and shoulder groove."),
        CharacterAnimation("dance_breakdance", "B-Boy Freeze Spin", AnimationCategory.DANCE, 2.2f, "128 BPM", "Dynamic drop, wide power pose and fast 360° breakdance twist."),
        CharacterAnimation("dance_moonwalk", "Moonwalk Glide", AnimationCategory.DANCE, 1.8f, "110 BPM", "Smooth backward moonwalk footwork with iconic lean and arm glide."),
        CharacterAnimation("dance_robot", "Robot Pop-Lock", AnimationCategory.DANCE, 2.4f, "96 BPM", "Stepped mechanical arm locks, head snaps, and crisp torso pops."),
        CharacterAnimation("dance_shuffle", "Shuffle Step", AnimationCategory.DANCE, 1.4f, "132 BPM", "Fast running-man footwork with tight alternating elbow pump."),
        CharacterAnimation("dance_salsa", "Salsa Groove", AnimationCategory.DANCE, 1.8f, "120 BPM", "Fluid hip sway, chest isolation, and rhythmic open-arm flair."),
        CharacterAnimation("dance_kpop", "K-Pop Sharp Pop", AnimationCategory.DANCE, 2.0f, "124 BPM", "Precision synchronized arm crosses, head tilt, and crisp beat hits."),
        CharacterAnimation("dance_victory", "Victory Boogie", AnimationCategory.DANCE, 1.7f, "126 BPM", "Celebratory side-step shimmy with high alternating fist pumps."),

        // --- COMBAT (8) ---
        CharacterAnimation("combat_guard", "Martial Guard", AnimationCategory.COMBAT, 1.6f, "STANCE", "Ready combat bounce with raised fists and weight shifting."),
        CharacterAnimation("combat_roundhouse", "Roundhouse Kick", AnimationCategory.COMBAT, 1.5f, "STRIKE", "Pivoted high roundhouse kick with counter-balanced guard arms."),
        CharacterAnimation("combat_uppercut", "Uppercut Combo", AnimationCategory.COMBAT, 1.6f, "COMBO", "Quick left jab into explosive rising right uppercut follow-through."),
        CharacterAnimation("combat_slash", "Blade Slash", AnimationCategory.COMBAT, 1.4f, "MELEE", "Diagonal overhead cleave with sweeping torso twist and recovery."),
        CharacterAnimation("combat_aura", "Power Charge", AnimationCategory.COMBAT, 2.2f, "SUPER", "Crouched power-up roar, shaking fists, and explosive chest flare."),
        CharacterAnimation("combat_ninja", "Ninja Dash", AnimationCategory.COMBAT, 1.3f, "AGILITY", "Low forward sprint lean with swept-back ninja arms."),
        CharacterAnimation("combat_backflip", "Acrobatic Backflip", AnimationCategory.COMBAT, 1.8f, "AERIAL", "Explosive squat, full 360° airborne tuck flip, and cushioned landing."),
        CharacterAnimation("combat_landing", "Hero Landing", AnimationCategory.COMBAT, 2.0f, "IMPACT", "Airborne descent into iconic three-point superhero ground slam."),

        // --- SPORTS (6) ---
        CharacterAnimation("sports_sprint", "Turbo Sprint", AnimationCategory.SPORTS, 0.9f, "CARDIO", "High-knee athletic sprint stride with strong opposite arm drive."),
        CharacterAnimation("sports_jump", "Vertical Leap", AnimationCategory.SPORTS, 1.4f, "POWER", "Deep counter-movement squat into high reach jump and soft landing."),
        CharacterAnimation("sports_boxing", "Shadow Boxing", AnimationCategory.SPORTS, 1.5f, "BOXING", "Bob-and-weave footwork with rapid left-right jab-cross flurries."),
        CharacterAnimation("sports_dunk", "Skyline Dunk", AnimationCategory.SPORTS, 1.9f, "HOOPS", "Gathering stride, soaring one-hand slam arc, and rim hang pose."),
        CharacterAnimation("sports_squat", "Power Squat Flow", AnimationCategory.SPORTS, 1.8f, "FITNESS", "Controlled deep squats with forward balance arms and strong lockout."),
        CharacterAnimation("sports_vault", "Parkour Stride", AnimationCategory.SPORTS, 1.5f, "PARKOUR", "Bounding parkour hurdle leap with tucked knees and forward roll swing."),

        // --- EMOTES (8) ---
        CharacterAnimation("emote_wave", "Friendly Wave", AnimationCategory.EMOTES, 1.6f, "SOCIAL", "Warm smile tilt and energetic overhead hand wave greeting."),
        CharacterAnimation("emote_dab", "Hype Dab", AnimationCategory.EMOTES, 1.4f, "MEME", "Snap head-tuck dab pose with extended skyward arm and knee dip."),
        CharacterAnimation("emote_mindblown", "Mind Blown", AnimationCategory.EMOTES, 1.8f, "REACT", "Both hands rush to temples then burst outward in shock."),
        CharacterAnimation("emote_laugh", "Laughing Hard", AnimationCategory.EMOTES, 1.6f, "JOY", "Head thrown back, shoulders shaking, and belly-laugh knee bounce."),
        CharacterAnimation("emote_bow", "Respect Bow", AnimationCategory.EMOTES, 2.0f, "GREET", "Polite deep waist bow with steady arms and respectful nod."),
        CharacterAnimation("emote_confused", "Confused Scratch", AnimationCategory.EMOTES, 2.0f, "THINK", "Tilted head, hand scratching temple, and puzzled shoulder shrug."),
        CharacterAnimation("emote_cheer", "Champion Cheer", AnimationCategory.EMOTES, 1.5f, "HYPE", "Jumping double fist-pump celebration with torso arch."),
        CharacterAnimation("emote_shy", "Shy Sway", AnimationCategory.EMOTES, 2.2f, "CUTE", "Gentle toe-in sway, tucked elbows, and bashful head tilt."),

        // --- CINEMATIC (6) ---
        CharacterAnimation("cine_idle", "Heroic Breathing", AnimationCategory.CINEMATIC, 2.6f, "IDLE", "Natural weight-shifted breathing idle with subtle head scan."),
        CharacterAnimation("cine_turntable", "360° Showcase", AnimationCategory.CINEMATIC, 4.0f, "TURNTABLE", "Clean sculptural A-pose rotating smoothly 360° for model inspection."),
        CharacterAnimation("cine_zerog", "Zero-G Float", AnimationCategory.CINEMATIC, 3.0f, "SCI-FI", "Weightless orbital drift with gentle trailing arms and legs."),
        CharacterAnimation("cine_zombie", "Zombie Shuffle", AnimationCategory.CINEMATIC, 2.0f, "HORROR", "Lurching uneven gait with outstretched arms and crooked head tilt."),
        CharacterAnimation("cine_catwalk", "Runway Strut", AnimationCategory.CINEMATIC, 1.6f, "FASHION", "Confident model stride with hip counter-sway and poised posture."),
        CharacterAnimation("cine_lookback", "Dramatic Look-Back", AnimationCategory.CINEMATIC, 2.8f, "TRAILER", "Slow heroic turn over the shoulder into a commanding final freeze.")
    )

    val objectShowcaseMoves: List<CharacterAnimation> = listOf(
        CharacterAnimation("obj_turntable", "360° Turntable", AnimationCategory.CINEMATIC, 4.0f, "SHOWROOM", "Smooth continuous 360° turntable spin to inspect Front, Side, and Back."),
        CharacterAnimation("obj_cruise", "Showroom Cruise", AnimationCategory.CINEMATIC, 2.2f, "DRIVE", "Subtle engine suspension bounce and dynamic cornering lean."),
        CharacterAnimation("obj_hover", "Anti-Gravity Hover", AnimationCategory.CINEMATIC, 2.8f, "FLOAT", "Weightless levitation drift with gentle pitch and roll banking."),
        CharacterAnimation("obj_hero_tilt", "Hero Angle Sweep", AnimationCategory.CINEMATIC, 2.6f, "CINEMA", "Sweeping ±55° presentation pan with crisp display tilt."),
        CharacterAnimation("obj_bounce", "Pop & Spin", AnimationCategory.EMOTES, 1.8f, "FX", "Playful elastic hop with crisp 360° showcase twist."),
        CharacterAnimation("obj_inspect", "All-Angle Inspect", AnimationCategory.CINEMATIC, 3.4f, "INSPECT", "Tilted full-orbit showcase revealing top, side, and back details.")
    )

    fun filterForSubject(
        isArticulatedHumanoid: Boolean,
        category: AnimationCategory,
        query: String
    ): List<CharacterAnimation> {
        val pool = if (isArticulatedHumanoid) all else objectShowcaseMoves
        val q = query.trim().lowercase()
        return pool.filter { anim ->
            val catOk = !isArticulatedHumanoid || category == AnimationCategory.ALL || anim.category == category
            val qOk = q.isEmpty() ||
                anim.name.lowercase().contains(q) ||
                anim.tag.lowercase().contains(q) ||
                anim.description.lowercase().contains(q)
            catOk && qOk
        }
    }

    fun filter(category: AnimationCategory, query: String): List<CharacterAnimation> =
        filterForSubject(true, category, query)

    fun findById(id: String): CharacterAnimation =
        all.firstOrNull { it.id == id }
            ?: objectShowcaseMoves.firstOrNull { it.id == id }
            ?: all.first()
}
