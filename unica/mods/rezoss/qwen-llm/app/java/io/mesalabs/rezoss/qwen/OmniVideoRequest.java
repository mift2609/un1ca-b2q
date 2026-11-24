// SPDX-License-Identifier: GPL-3.0-or-later
package io.mesalabs.rezoss.qwen;

import java.io.IOException;
import org.json.JSONArray;
import org.json.JSONObject;

/** Google Interactions REST schema. Samsung preset identifiers are sent verbatim first. */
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
            // Intentionally no rewritten preset recipe or automatic second paid request.
            text="Generate a video using the supplied photos as subject references. Keep the subjects recognizable. Samsung Gallery video preset identifier: " + preset + ". Apply this preset to the video.";
        }
        if(text.trim().isEmpty()||text.length()>8000)throw new IOException("Invalid video prompt");
        input.put(new JSONObject().put("type","text").put("text",text));
        return new JSONObject().put("model",VideoSettingsStore.MODEL).put("input",input)
                .put("background",true).put("store",true)
                .put("response_format",new JSONObject().put("type","video").put("aspect_ratio",aspect)
                    .put("duration",seconds+"s").put("resolution",resolution));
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
