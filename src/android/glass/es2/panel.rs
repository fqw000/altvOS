use super::*;

const FIELD: &str = include_str!("../../../../ui/panel-field-es2.frag");
const LENSES: &str = include_str!("../../../../ui/panel-es2.frag");
const SCALE: f32 = 100.;
const WIDTH: i32 = 560;
const HEIGHT: i32 = 640;

#[derive(PartialEq)]
struct Layout {
    shift: f32,
    bottom_shift: f32,
    focus: i32,
    rows: Option<usize>,
}

pub(in crate::android::glass) struct Panel {
    background: glow::Program,
    lens: glow::Program,
    triangle: glow::Buffer,
    target: glow::Framebuffer,
    field: glow::Texture,
    output: glow::Texture,
    art: glow::Texture,
    rect: glow::UniformLocation,
    light: glow::UniformLocation,
    last: Option<(Scene, Option<Image>, Layout)>,
}

impl Panel {
    pub(in crate::android::glass) fn new(gl: &Context) -> Result<Self, String> {
        unsafe {
            let background = link_program(gl, VERTEX, FIELD)?;
            let lens =
                link_program(gl, VERTEX, LENSES).inspect_err(|_| gl.delete_program(background))?;
            let mut buffer = None;
            let mut framebuffer = None;
            let mut textures = Vec::new();
            let result = (|| {
                let loc = |p, name| {
                    gl.get_uniform_location(p, name)
                        .ok_or_else(|| format!("Missing panel uniform {name}"))
                };
                let art_sampler = loc(background, "artwork")?;
                let poster = loc(background, "poster")?;
                let previous = gl.get_parameter_program(glow::CURRENT_PROGRAM);
                gl.use_program(Some(background));
                gl.uniform_1_i32(Some(&art_sampler), 1);
                gl.uniform_1_i32(Some(&poster), 2);
                gl.use_program(previous);
                let triangle = make_triangle(gl)?;
                buffer = Some(triangle);
                let target = gl.create_framebuffer()?;
                framebuffer = Some(target);
                let mut allocate = |w, h, data| {
                    let tex = rgba_texture(gl, w, h, data, glow::RGBA)?;
                    textures.push(tex);
                    Ok::<_, String>(tex)
                };
                Ok(Self {
                    background,
                    lens,
                    triangle,
                    target,
                    field: allocate(256, 256, None)?,
                    output: allocate(WIDTH, HEIGHT, None)?,
                    art: allocate(512, 288, Some(ART))?,
                    rect: loc(lens, "rect")?,
                    light: loc(lens, "light")?,
                    last: None,
                })
            })();
            if result.is_err() {
                for t in textures {
                    gl.delete_texture(t);
                }
                if let Some(b) = buffer {
                    gl.delete_buffer(b);
                }
                if let Some(f) = framebuffer {
                    gl.delete_framebuffer(f);
                }
                gl.delete_program(background);
                gl.delete_program(lens);
            }
            result
        }
    }

    pub(in crate::android::glass) fn release(self, gl: &Context) {
        unsafe {
            for t in [self.field, self.output, self.art] {
                gl.delete_texture(t);
            }
            gl.delete_framebuffer(self.target);
            gl.delete_buffer(self.triangle);
            gl.delete_program(self.lens);
            gl.delete_program(self.background);
        }
    }

    pub(in crate::android::glass) fn render(
        &mut self,
        wall: &BasicWall,
        ui: &Launcher,
    ) -> Result<(), String> {
        let mut scene = Scene::current(ui);
        scene.wall = wall.revision;
        scene.wall_dim = ui.get_wall_dim();
        let quick = ui.get_quick() >= 0;
        let layout = Layout {
            rows: quick.then(|| ui.get_quick_count() as usize),
            focus: if quick {
                ui.get_quick_index() - ui.get_quick_start()
            } else {
                ui.get_sheet_focus()
            },
            shift: if quick {
                0.
            } else {
                0.8 * (1. - ui.get_opened())
            },
            bottom_shift: ui.get_bottom_shift(),
        };
        let poster = ui.get_has_poster().then(|| ui.get_overlay_poster());
        let capture = self
            .last
            .as_ref()
            .is_none_or(|(s, img, _)| *s != scene || *img != poster);
        if !capture && self.last.as_ref().is_some_and(|(_, _, l)| *l == layout) {
            return Ok(());
        }
        let gl = &wall.gl;
        render_pass::<3>(gl, self.triangle, self.target, || {
            if capture {
                self.capture(wall, scene, poster.as_ref())?;
            }
            self.draw(gl, ui, &layout)
        })?;
        if self.last.is_none() {
            ui.set_panel_glass(unsafe {
                BorrowedOpenGLTextureBuilder::new_gl_2d_rgba_texture(
                    self.output.0,
                    [WIDTH as u32, HEIGHT as u32].into(),
                )
                .build()
            });
            ui.set_es2_panel_ready(true);
        }
        self.last = Some((scene, poster, layout));
        Ok(())
    }

    fn attach(&self, gl: &Context, tex: glow::Texture) -> Result<(), String> {
        unsafe {
            gl.framebuffer_texture_2d(
                glow::FRAMEBUFFER,
                glow::COLOR_ATTACHMENT0,
                glow::TEXTURE_2D,
                Some(tex),
                0,
            );
            if gl.check_framebuffer_status(glow::FRAMEBUFFER) != glow::FRAMEBUFFER_COMPLETE {
                return Err("Incomplete control panel framebuffer".into());
            }
        }
        Ok(())
    }

    // Only the background needs a mip chain. A power-of-two crop supports
    // core GLES 2 and remains fixed while the controls slide or change focus.
    fn capture(&self, wall: &BasicWall, s: Scene, image: Option<&Image>) -> Result<(), String> {
        let gl = &wall.gl;
        self.attach(gl, self.field)?;
        unsafe {
            gl.viewport(0, 0, 256, 256);
            gl.use_program(Some(self.background));
            gl.active_texture(glow::TEXTURE2);
            let poster = image
                .and_then(|img| {
                    i_slint_renderer_skia::with_raster_rgba(img, |w, h, data| {
                        rgba_texture(gl, w, h, Some(data), glow::RGBA)
                    })
                })
                .transpose()?;
            gl.bind_texture(glow::TEXTURE_2D, Some(poster.unwrap_or(self.art)));
            gl.active_texture(glow::TEXTURE1);
            gl.bind_texture(glow::TEXTURE_2D, Some(self.art));
            gl.active_texture(glow::TEXTURE0);
            gl.bind_texture(
                glow::TEXTURE_2D,
                if s.wall > 0 {
                    wall.texture
                } else {
                    Some(self.art)
                },
            );
            let loc = |name| gl.get_uniform_location(self.background, name);
            gl.uniform_4_f32_slice(loc("tint").as_ref(), &s.tint_art);
            gl.uniform_3_f32_slice(loc("lower").as_ref(), &s.lower);
            gl.uniform_4_f32(
                loc("layer").as_ref(),
                0.76 + 0.24 * s.entrance,
                if s.wall > 0 { 1. - s.wall_dim } else { -1. },
                s.dimming,
                if poster.is_some() { 1. } else { 0. },
            );
            gl.draw_arrays(glow::TRIANGLES, 0, 3);
            if let Some(t) = poster {
                gl.delete_texture(t);
            }
            self.attach(gl, self.output)?;
            gl.bind_texture(glow::TEXTURE_2D, Some(self.field));
            gl.generate_mipmap(glow::TEXTURE_2D);
            gl.tex_parameter_i32(
                glow::TEXTURE_2D,
                glow::TEXTURE_MIN_FILTER,
                glow::LINEAR_MIPMAP_LINEAR as i32,
            );
        }
        Ok(())
    }

    fn draw(&self, gl: &Context, ui: &Launcher, layout: &Layout) -> Result<(), String> {
        let lenses = ui.get_lenses();
        let light = lenses
            .row_data(layout.focus as usize)
            .map(|r| (r.x + r.w * 0.5, r.y + r.h * 0.5))
            .unwrap_or((3., 0.));
        unsafe {
            gl.active_texture(glow::TEXTURE0);
            gl.bind_texture(glow::TEXTURE_2D, Some(self.field));
            gl.use_program(Some(self.lens));
            let draw = |rect: [f32; 4], mode| {
                let [x, y, w, h] = rect.map(|v| (v * SCALE).round() as i32);
                gl.viewport(x, y, w, h);
                gl.uniform_4_f32_slice(Some(&self.rect), &rect);
                gl.uniform_4_f32(Some(&self.light), light.0, light.1, layout.shift, mode);
                gl.draw_arrays(glow::TRIANGLES, 0, 3);
            };
            draw([0., 0., 5.6, 6.4], 0.);
            for (i, r) in lenses.iter().enumerate() {
                if let Some(count) = layout.rows {
                    if i >= count {
                        break;
                    }
                } else if i == 0 || i == 2 || (i == 12 && layout.focus < 8) {
                    continue;
                }
                let power = layout.rows.is_none() && i == 3;
                draw([r.x, r.y, r.w, r.h], if power { 2. } else { 1. });
            }
        }
        Ok(())
    }
}
