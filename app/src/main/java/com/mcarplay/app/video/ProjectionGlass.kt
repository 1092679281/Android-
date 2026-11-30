package com.mcarplay.app.video

/** A bounded, wall-clock animation; never extrapolate or move the input geometry. */
internal object ProjectionMotion {
    const val PAGE_MS = 220L
    const val PRESS_MS = 140L

    /** Critically damped response, normalized at the deadline; no overshoot of hit geometry. */
    fun pressEase(elapsedMs: Long): Float {
        val t = (elapsedMs.toDouble() / PRESS_MS).coerceIn(0.0, 1.0)

        fun response(x: Double): Double = 1.0 - (1.0 + 6.0 * x) * kotlin.math.exp(-6.0 * x)
        return (response(t) / response(1.0)).coerceIn(0.0, 1.0).toFloat()
    }

    fun ease(
        elapsedMs: Long,
        durationMs: Long,
    ): Float {
        val t = (elapsedMs.toDouble() / durationMs.coerceAtLeast(1L)).coerceIn(0.0, 1.0)
        return (1.0 - (1.0 - t) * (1.0 - t) * (1.0 - t)).toFloat()
    }
}

/** All coordinates are in height-normalized, top-left screen space. UI is premultiplied. */
internal object ProjectionGlass {
    fun panels(layout: ProjectedDashboardLayout): List<ProjectionRect> =
        listOf(layout.rail) +
            when (layout.page) {
                ProjectionPage.DASHBOARD -> listOf(layout.content, layout.panel)
                ProjectionPage.NAVIGATION -> listOfNotNull(layout.content, layout.miniPanel)
                ProjectionPage.WIDGETS -> layout.widgetCards.ifEmpty { listOf(layout.workspace) }
                else -> listOf(layout.workspace)
            }

    fun normalized(
        rect: ProjectionRect?,
        height: Int,
    ): FloatArray =
        if (rect == null) {
            floatArrayOf(-2f, -2f, -1f, -1f)
        } else {
            floatArrayOf(
                rect.left.toFloat() / height,
                rect.top.toFloat() / height,
                rect.right.toFloat() / height,
                rect.bottom.toFloat() / height,
            )
        }

    const val VERTEX = "attribute vec2 p; attribute vec2 t; varying vec2 v; void main(){gl_Position=vec4(p,0.,1.);v=t;}"

    // Wallpaper-only optics: no readback, no live map or glyph blur. 5 taps inside glass, 1 outside.
    const val FRAGMENT = """
        #ifdef GL_FRAGMENT_PRECISION_HIGH
        precision highp float;
        #else
        precision mediump float;
        #endif
        varying vec2 v;
        uniform sampler2D s;
        uniform sampler2D wall;
        uniform float aspect;
        uniform float pixel;
        uniform float dark;
        uniform float reveal;
        uniform vec4 card0;
        uniform vec4 card1;
        uniform vec4 card2;
        uniform vec4 pressed;
        uniform float pressure;
        uniform vec4 focused;
        float rounded(vec2 q, vec4 r, float radius) {
            vec2 halfSize = (r.zw-r.xy)*0.5;
            float rad = min(radius, min(halfSize.x, halfSize.y));
            vec2 d = abs(q-(r.xy+r.zw)*0.5)-halfSize+rad;
            return length(max(d,0.0))+min(max(d.x,d.y),0.0)-rad;
        }
        vec3 sampleWall(vec2 q) {
            return texture2D(wall, clamp(q/vec2(aspect,1.0),vec2(0.0),vec2(1.0))).rgb;
        }
        void main() {
            vec2 q = v*vec2(aspect,1.0);
            float a = rounded(q,card0,0.035);
            float b = rounded(q,card1,0.035);
            float c = rounded(q,card2,0.035);
            vec4 r = a < b ? card0 : card1;
            if (c < min(a,b)) r=card2;
            float d = min(min(a,b),c);
            vec3 base = sampleWall(q);
            if (d < pixel*2.0) {
                float coverage = 1.0-smoothstep(-pixel,pixel,d);
                float edge = 1.0-smoothstep(0.0,0.030,abs(d));
                vec2 delta = q-(r.xy+r.zw)*0.5;
                vec2 direction = delta/max(length(delta),0.001);
                vec2 lens = q-direction*edge*0.013;
                float blur = 0.008;
                vec3 frosted = sampleWall(lens)*0.40;
                frosted += (sampleWall(lens+vec2(blur,0.0))+sampleWall(lens-vec2(blur,0.0))
                    +sampleWall(lens+vec2(0.0,blur))+sampleWall(lens-vec2(0.0,blur)))*0.15;
                vec3 tint = mix(vec3(0.96,0.98,1.0),vec3(0.075,0.13,0.22),dark);
                frosted = mix(frosted,tint,mix(0.64,0.58,dark));
                float rim = (1.0-smoothstep(pixel,pixel*3.0,abs(d)));
                float specular = max(0.0,dot(direction,normalize(vec2(-0.65,-1.0))));
                frosted = mix(frosted,vec3(1.0),rim*(0.13+0.32*specular));
                base = mix(base,frosted,coverage);
            }
            vec4 ui = texture2D(s,v);
            vec3 color = ui.rgb*reveal + base*(1.0-ui.a*reveal);
            if (pressure > 0.0) {
                float mask = 1.0-smoothstep(-pixel,pixel,rounded(q,pressed,0.024));
                color = mix(color, mix(vec3(0.08,0.18,0.28),vec3(1.0),dark),mask*pressure*0.18);
            }
            if (focused.x >= 0.0) {
                float fd = rounded(q,focused+vec4(pixel*3.0,pixel*3.0,-pixel*3.0,-pixel*3.0),0.022);
                float ring = 1.0-smoothstep(pixel*0.6,pixel*2.4,abs(fd));
                color = mix(color,mix(vec3(0.04,0.35,0.85),vec3(0.43,0.78,1.0),dark),ring*0.94);
            }
            gl_FragColor = vec4(clamp(color,0.0,1.0),1.0);
        }
    """
}
