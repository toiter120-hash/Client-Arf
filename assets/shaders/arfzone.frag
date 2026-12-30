#define HIGHP
uniform sampler2D u_texture;
uniform vec2 u_texsize;
uniform vec2 u_invsize;
uniform vec2 u_offset;
uniform float u_time;
uniform float u_fillAlpha;
uniform float u_borderAlpha;
uniform float u_shimmer; // 0 = турели (анимированные волны/сканер), 1 = хилки/регенераторы, 2 = ускорители (энергетический край)
varying vec2 v_texCoords;

void main(){
    vec2 T = v_texCoords.xy;
    vec4 color = texture2D(u_texture, T);
    vec2 coords = (T * u_texsize) + u_offset;

    // 8-направленное сглаженное кольцо для чёткого и плавного внешнего края без лесенок
    vec2 s1 = u_invsize * 2.0;
    vec2 d1 = u_invsize * 1.45;
    vec4 n1 = texture2D(u_texture, T + vec2( s1.x,  0.0));
    vec4 n2 = texture2D(u_texture, T + vec2(-s1.x,  0.0));
    vec4 n3 = texture2D(u_texture, T + vec2( 0.0,  s1.y));
    vec4 n4 = texture2D(u_texture, T + vec2( 0.0, -s1.y));
    vec4 n5 = texture2D(u_texture, T + vec2( d1.x,  d1.y));
    vec4 n6 = texture2D(u_texture, T + vec2(-d1.x,  d1.y));
    vec4 n7 = texture2D(u_texture, T + vec2( d1.x, -d1.y));
    vec4 n8 = texture2D(u_texture, T + vec2(-d1.x, -d1.y));
    vec4 outerMax = max(max(max(n1, n2), max(n3, n4)), max(max(n5, n6), max(n7, n8)));

    // Слой мягкого внешнего ореола
    vec2 s2 = u_invsize * 4.6;
    vec4 h1 = texture2D(u_texture, T + vec2( s2.x,  0.0));
    vec4 h2 = texture2D(u_texture, T + vec2(-s2.x,  0.0));
    vec4 h3 = texture2D(u_texture, T + vec2( 0.0,  s2.y));
    vec4 h4 = texture2D(u_texture, T + vec2( 0.0, -s2.y));
    vec4 haloMax = max(max(h1, h2), max(h3, h4));

    if(color.a < 0.05){
        if(outerMax.a > 0.2){
            if(u_shimmer > 1.5){
                // Ускоряющие проекторы: светящийся двойной кант с бегущей энергетической волной
                float wave = 0.5 + 0.5 * sin((coords.x * 0.14 - coords.y * 0.14) - u_time * 0.09);
                float pulse = smoothstep(0.15, 0.85, 0.5 + 0.5 * sin((coords.x + coords.y) * 0.20 + u_time * 0.06));
                vec3 rimCol = mix(outerMax.rgb, vec3(1.0, 0.97, 0.84), 0.30 + 0.42 * wave);
                float rimA = clamp(u_borderAlpha * (0.78 + 0.26 * pulse), 0.0, 1.0);
                gl_FragColor = vec4(rimCol, rimA);
            }else if(u_shimmer > 0.5){
                // Хилки / регенераторы: мягкий светящийся край
                float wave = 0.5 + 0.5 * sin((coords.x + coords.y) * 0.10 - u_time * 0.06);
                vec3 rimCol = mix(outerMax.rgb, vec3(0.92, 1.0, 0.94), 0.18 + 0.20 * wave);
                gl_FragColor = vec4(rimCol, u_borderAlpha);
            }else{
                // Турели: контрастный край с плавным бегущим световым импульсом
                float rimWave = 0.5 + 0.5 * sin((coords.x * 0.11 - coords.y * 0.11) - u_time * 0.08);
                vec3 rimCol = mix(outerMax.rgb, vec3(1.0, 0.92, 0.92), 0.14 + 0.26 * rimWave);
                float rimA = clamp(u_borderAlpha * (0.86 + 0.18 * rimWave), 0.0, 1.0);
                gl_FragColor = vec4(rimCol, rimA);
            }
        }else if(haloMax.a > 0.2){
            // Мягкое внешнее свечение вокруг границы зоны
            float wave = 0.5 + 0.5 * sin((coords.x * 0.12 - coords.y * 0.12) - u_time * 0.08);
            float haloStrength = u_shimmer > 1.5 ? (0.28 + 0.14 * wave) : (u_shimmer > 0.5 ? 0.18 : (0.14 + 0.08 * wave));
            vec3 haloCol = mix(haloMax.rgb, vec3(1.0, 0.96, 0.88), u_shimmer > 1.5 ? 0.25 : 0.12);
            gl_FragColor = vec4(haloCol, u_borderAlpha * haloStrength);
        }else{
            gl_FragColor = vec4(0.0);
        }
        return;
    }

    // Внутренняя часть зоны: определяем близость к краю для красивой фаски и градиента
    float minNear = min(min(n1.a, n2.a), min(n3.a, n4.a));
    float minMid = min(min(h1.a, h2.a), min(h3.a, h4.a));

    vec2 s3 = u_invsize * 8.0;
    float minFar = min(
        min(texture2D(u_texture, T + vec2(s3.x, 0.0)).a, texture2D(u_texture, T - vec2(s3.x, 0.0)).a),
        min(texture2D(u_texture, T + vec2(0.0, s3.y)).a, texture2D(u_texture, T - vec2(0.0, s3.y)).a)
    );

    float a = u_fillAlpha;
    vec3 outCol = color.rgb;

    if(u_shimmer > 1.5){
        // Ускоряющие проекторы: внутренняя светящаяся кромка + бегущие искры ускорения
        float wave = 0.5 + 0.5 * sin((coords.x * 0.14 - coords.y * 0.14) - u_time * 0.09);
        if(minNear < 0.2){
            outCol = mix(color.rgb, vec3(1.0, 0.98, 0.88), 0.35 * wave + 0.15);
            a = max(a, min(0.88, u_borderAlpha * (0.58 + 0.20 * wave)));
        }else if(minMid < 0.2){
            float band = smoothstep(0.25, 0.85, 0.5 + 0.5 * sin((coords.x + coords.y) * 0.22 - u_time * 0.07));
            outCol = mix(color.rgb, vec3(1.0, 0.97, 0.88), 0.14 * band);
            a = max(a, u_fillAlpha * (1.75 + 0.65 * band));
        }else if(minFar < 0.2){
            a = max(a, u_fillAlpha * 1.32);
        }

        if(mod(coords.y * 0.5 + coords.x * 0.25 - u_time * 0.25, 28.0) > 24.0 &&
           mod(coords.x * 0.33 + coords.y * 0.10 - u_time * 0.25, 20.0) > 17.0){
            outCol = mix(outCol, vec3(1.0, 0.98, 0.90), 0.22);
            a = max(a, u_fillAlpha * 2.4 * (0.6 + 0.4 * sin(u_time * 0.02)));
        }
    }else if(u_shimmer > 0.5){
        // Хилки и регенераторы
        if(minNear < 0.2){
            a = max(a, min(0.75, u_borderAlpha * 0.40));
        }else if(minMid < 0.2){
            a = max(a, u_fillAlpha * 1.45);
        }
        if(mod(coords.y * 0.5 + coords.x * 0.25 - u_time * 0.22, 30.0) > 26.0 &&
           mod(coords.x * 0.33 + coords.y * 0.10 - u_time * 0.22, 22.0) > 19.0){
            a = max(a, u_fillAlpha * 2.1 * (0.6 + 0.4 * sin(u_time * 0.02)));
        }
    }else{
        // Турели: плавно бегущие диагональные тактические волны и переливающиеся радарные блики внутри круга
        float diagA = 0.5 + 0.5 * sin((coords.x * 0.055 + coords.y * 0.055) - u_time * 0.055);
        float diagB = 0.5 + 0.5 * sin((coords.x * 0.045 - coords.y * 0.075) + u_time * 0.038);
        float waveBand = smoothstep(0.68, 0.97, diagA);
        float crossGlint = smoothstep(0.74, 0.98, diagA * diagB);
        float fineLines = smoothstep(0.86, 0.98, 0.5 + 0.5 * sin((coords.y * 0.22 - coords.x * 0.11) - u_time * 0.07));

        float energy = clamp(waveBand * 0.55 + crossGlint * 0.85 + fineLines * 0.35, 0.0, 1.0);
        outCol = mix(color.rgb, vec3(1.0, 0.93, 0.95), energy * 0.28);
        a = u_fillAlpha * (0.90 + 1.15 * energy);

        if(minNear < 0.2){
            float edgePulse = 0.5 + 0.5 * sin((coords.x - coords.y) * 0.14 - u_time * 0.08);
            outCol = mix(outCol, vec3(1.0, 0.94, 0.96), 0.24 * edgePulse);
            a = max(a, min(0.78, u_borderAlpha * (0.38 + 0.14 * edgePulse)));
        }else if(minMid < 0.2){
            a = max(a, u_fillAlpha * (1.55 + 0.45 * waveBand));
        }else if(minFar < 0.2){
            a = max(a, u_fillAlpha * 1.22);
        }
    }

    gl_FragColor = vec4(outCol, clamp(a, 0.0, 1.0));
}
