// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.rezoss.qwen;

import java.io.IOException;
import org.json.JSONArray;
import org.json.JSONObject;

/** Google Interactions REST schema. ROM-authored preset prompts are shared by API providers. */
final class OmniVideoRequest {
    static JSONObject build(JSONObject request) throws Exception {
        String aspect=request.getString("aspect"), resolution=request.getString("resolution");
        int seconds=request.getInt("seconds");
        if (!("9:16".equals(aspect)||"16:9".equals(aspect)) || seconds<3 || seconds>15)
            throw new IOException("Unsupported Gallery video options");
        if (!resolution.matches("360p|720p|1080p|4k")) throw new IOException("Unsupported video resolution");
        JSONArray images=request.getJSONArray("images"),input=new JSONArray();
        if(images.length()<1||images.length()>6)throw new IOException("Omni supports 1 to 6 reference photos");
        for(int i=0;i<images.length();i++) {
            String image=images.getString(i);
            if(image.length()>4*1024*1024||!image.matches("[A-Za-z0-9+/]+={0,2}"))throw new IOException("Invalid reference image");
            input.put(new JSONObject().put("type","image").put("mime_type","image/jpeg").put("data",image));
        }
        String text;
        if("PROMPT".equals(request.getString("mode"))) text=request.getString("prompt");
        else {
            if(!"PRESET".equals(request.getString("mode")))throw new IOException("Unsupported Gallery mode");
            String preset=request.getString("preset");
            if(!preset.matches("retro_game|diorama|birthday|good_vibes|snap_cuts|doodle_deco|collage|photo_booth"))
                throw new IOException("Unknown Samsung video preset");
            text=presetPrompt(preset);
        }
        if(text.trim().isEmpty()||text.length()>8000)throw new IOException("Invalid video prompt");
        input.put(new JSONObject().put("type","text").put("text",text));
        return new JSONObject().put("model",VideoSettingsStore.MODEL).put("input",input)
                .put("background",true).put("store",true)
                .put("response_format",new JSONObject().put("type","video").put("aspect_ratio",aspect)
                    .put("duration",seconds+"s").put("resolution",resolution));
    }
    /** ROM-authored visual descriptions; not Samsung server preset recipes. */
    static String presetPrompt(String preset) throws IOException {
        switch(preset) {
            case "snap_cuts": return "Use the supplied reference images to identify the main subject and relevant visual details. Preserve the subject's recognizable identity while applying the requested visual transformation. Adapt actions to the subject: use natural expressions for people and appropriate movement for animals or objects. Infer unspecified settings and supporting elements from the references. Begin the requested animation immediately. Do not add text, logos, or unrelated subjects. Candid, sun-drenched handheld montage of the main subject in a location or activity inferred from the reference images. Fast-paced, natural jump cuts shifting between intimate close-ups, candid motion shots, wide scenic frames, and warm, unposed interactions with the camera where appropriate to the subject. Bright natural sunlight, organic camera movement, authentic documentary feel, and vibrant, airy color tones.";
            case "collage": return "Use the supplied reference images to identify the main subject and relevant visual details. Preserve the subject's recognizable identity while applying the requested visual transformation. Adapt actions to the subject: use natural expressions for people and appropriate movement for animals or objects. Infer unspecified settings and supporting elements from the references. Begin the requested animation immediately. Do not add text, logos, or unrelated subjects. Animated scrapbook collage set against a textured, crumpled off-white paper background. A central Polaroid-style frame showcases the main subject, while surrounding white-bordered photo cutouts and paper stickers of secondary moments or objects drawn from the reference images pop into frame sequentially with subtle stop-motion jitter. Accented with hand-drawn pastel stars, playful doodles, and strips of patterned washi tape. Tactile paper craft aesthetic with lively, rhythmic pacing.";
            case "photo_booth": return "Use the supplied reference images to identify the main subject and relevant visual details. Preserve the subject's recognizable identity while applying the requested visual transformation. Adapt actions to the subject: use natural expressions for people and appropriate movement for animals or objects. Infer unspecified settings and supporting elements from the references. Begin the requested animation immediately. Do not add text, logos, or unrelated subjects. A four-panel 2x2 photo booth grid within a portrait canvas, framed by a soft pastel border, featuring the same main subject against a clean, neutral studio backdrop. The four panels animate and populate sequentially, each capturing a distinct, playful pose and candid expression for a person, or an appropriate variation in movement or viewing angle for an animal or object, before all four panels settle into gentle, synchronized motion. Bright, even studio lighting, crisp focus, and a fun, nostalgic photo booth aesthetic.";
            case "retro_game": return "Use the supplied reference images to identify the main subject and relevant visual details. Preserve the subject's recognizable identity while applying the requested visual transformation. Adapt actions to the subject: use natural expressions for people and appropriate movement for animals or objects. Infer unspecified settings and supporting elements from the references. Begin the requested animation immediately. Do not add text, logos, or unrelated subjects. Detailed 16-bit pixel art side-scrolling animation of the main subject moving dynamically across an environment inferred from the reference images. Smooth horizontal camera tracking as the character performs one energetic action appropriate to the subject, such as a jump to collect a glowing, floating retro item in mid-air. Layered parallax background, crisp pixel textures, vibrant retro color palette, and classic arcade game animation physics.";
            case "diorama": return "Use the supplied reference images to identify the main subject and relevant visual details. Preserve the subject's recognizable identity while applying the requested visual transformation. Adapt actions to the subject: use natural expressions for people and appropriate movement for animals or objects. Infer unspecified settings and supporting elements from the references. Begin the requested animation immediately. Do not add text, logos, or unrelated subjects. Charming handcrafted stop-motion claymation diorama of the main subject inside a cozy, intricately detailed miniature setting inferred from the reference images. Subtle, slightly choppy stop-motion character animation with visible clay fingerprints, miniature craft textures, and tiny handmade props. Warm, focused overhead lighting and a shallow tilt-shift depth of field that emphasizes the miniature scale.";
            case "doodle_deco": return "Use the supplied reference images to identify the main subject and relevant visual details. Preserve the subject's recognizable identity while applying the requested visual transformation. Adapt actions to the subject: use natural expressions for people and appropriate movement for animals or objects. Infer unspecified settings and supporting elements from the references. Begin the requested animation immediately. Do not add text, logos, or unrelated subjects. Vibrant mixed-media video of the main subject against a bold, solid-colored studio backdrop. Energetic, hand-drawn chalk and marker-style animations in white, yellow, pink, and light blue appear and dance dynamically around the subject, featuring sketchy outlines tracing their movement, twinkling stars, playful squiggles, and glowing accent shapes. High-contrast lighting, crisp editorial look, and upbeat pop-art energy.";
            case "good_vibes": return "Use the supplied reference images to identify the main subject and relevant visual details. Preserve the subject's recognizable identity while applying the requested visual transformation. Adapt actions to the subject: use natural expressions for people and appropriate movement for animals or objects. Infer unspecified settings and supporting elements from the references. Begin the requested animation immediately. Do not add text, logos, or unrelated subjects. Minimalist editorial studio portrait of the main subject against a clean, plain wall bathed in rich, warm golden-hour amber sunlight, casting a soft, elongated shadow behind them. Natural, relaxed subtle movement; for a person, a calm, confident expression toward the camera. Clean composition, warm analog color grading, soft directional lighting, and an effortless, serene mood.";
            case "birthday": return "Use the supplied reference images to identify the main subject and relevant visual details. Preserve the subject's recognizable identity while applying the requested visual transformation. Adapt actions to the subject: use natural expressions for people and appropriate movement for animals or objects. Infer unspecified settings and supporting elements from the references. Begin the requested animation immediately. Do not add text, logos, or unrelated subjects. Warm cinematic slow-motion portrait of the main subject in a festive celebration setting. Colorful helium balloons float gently upward out of frame as vibrant confetti and streamers rain down through the air. For a person, transition naturally from a soft smile to a bright, joyful laugh; for an animal or object, use gentle, appropriate movement in the festive scene. Cozy indoor ambiance with glowing warm bokeh fairy lights in the background, shallow depth of field, soft 35mm film grain, and rich, inviting color tones.";
            default: throw new IOException("Unknown Samsung video preset");
        }
    }
    /** OpenRouter video-generation schema, also used by compatible custom endpoints. */
    static JSONObject routed(JSONObject request,String model)throws Exception {
        JSONObject validated=build(request);
        JSONArray input=validated.getJSONArray("input"),references=new JSONArray();
        for(int i=0;i<input.length()-1;i++)references.put(new JSONObject().put("type","image_url")
            .put("image_url",new JSONObject().put("url","data:image/jpeg;base64,"+input.getJSONObject(i).getString("data"))));
        return new JSONObject().put("model",model).put("prompt",input.getJSONObject(input.length()-1).getString("text"))
            .put("input_references",references).put("duration",request.getInt("seconds"))
            .put("aspect_ratio",request.getString("aspect")).put("resolution",request.getString("resolution").replace("4k","4K"));
    }
    static String video(JSONObject reply) throws Exception {
        if(!"completed".equals(reply.optString("status")))throw new IOException("Google video generation did not complete");
        JSONArray steps=reply.optJSONArray("steps");
        if(steps!=null)for(int i=0;i<steps.length();i++) {
            JSONObject step=steps.optJSONObject(i);if(step==null||!"model_output".equals(step.optString("type")))continue;
            JSONArray content=step.optJSONArray("content");if(content==null)continue;
            for(int j=0;j<content.length();j++) {
                JSONObject part=content.optJSONObject(j);
                if(part!=null&&"video".equals(part.optString("type"))&&"video/mp4".equals(part.optString("mime_type"))) {
                    String bytes=part.optString("data");
                    if(!bytes.isEmpty())return bytes;
                }
            }
        }
        throw new IOException("Google returned no inline MP4; generation may be blocked or unavailable");
    }
}
