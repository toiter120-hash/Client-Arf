#define HIGHP
uniform sampler2D u_texture;
uniform vec2 u_texsize;
uniform vec2 u_invsize;
uniform vec2 u_offset;
uniform float u_time;
uniform float u_fillAlpha;
uniform float u_borderAlpha;
uniform float u_shimmer;
varying vec2 v_texCoords;

void main(){
    vec2 T = v_texCoords.xy;
    vec4 color = texture2D(u_texture, T);
    vec2 stepv = u_invsize * 2.0;

    vec4 n1 = texture2D(u_texture, T + vec2(stepv.x, 0.0));
    vec4 n2 = texture2D(u_texture, T - vec2(stepv.x, 0.0));
    vec4 n3 = texture2D(u_texture, T + vec2(0.0, stepv.y));
    vec4 n4 = texture2D(u_texture, T - vec2(0.0, stepv.y));
    vec4 maxed = max(max(n1, n2), max(n3, n4));

    if(color.a < 0.05 && maxed.a > 0.2){
        gl_FragColor = vec4(maxed.rgb, u_borderAlpha);
    }else if(color.a >= 0.05){
        float a = u_fillAlpha;
        if(u_shimmer > 0.5){
            vec2 coords = (T * u_texsize) + u_offset;
            if(mod(coords.y * 0.5 + coords.x * 0.25 - u_time * 0.25, 28.0) > 24.0 &&
               mod(coords.x * 0.33 + coords.y * 0.10 - u_time * 0.25, 20.0) > 17.0){
                a = max(u_fillAlpha * 2.4 * (0.6 + 0.4 * sin(u_time * 0.02)), u_fillAlpha);
            }
        }
        gl_FragColor = vec4(color.rgb, a);
    }else{
        gl_FragColor = vec4(0.0);
    }
}
