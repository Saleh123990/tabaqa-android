#include "slicer.hpp"
#include <algorithm>
#include <fstream>
#include <map>
#include <memory>
#include <mutex>
#include <nlohmann/json.hpp>
#include "libslic3r/libslic3r.h"
#include "libslic3r/GCode/GCodeProcessor.hpp"
#include "libslic3r/GCode/ThumbnailData.hpp"
#include "libslic3r/Format/bbs_3mf.hpp"
#include "libslic3r/Semver.hpp"
#include "libslic3r/Model.hpp"
#include "libslic3r/ModelArrange.hpp"
#include "libslic3r/Orient.hpp"
#include "libslic3r/PresetBundle.hpp"
#include "libslic3r/Print.hpp"
#include "libslic3r/TriangleMesh.hpp"
#include "libslic3r/Utils.hpp"

using namespace Slic3r;
using json = nlohmann::json;
namespace app {
static std::mutex busy; // the engine keeps global state: one job at a time

void init(const std::string &data, const std::string &tmp)
{
    set_data_dir(data);
    set_resources_dir(data);
    set_var_dir(data);
    set_temporary_dir(tmp);
    set_logging_level(1);
}

static Model read(const std::string &path)
{
    Model m;
    if (path.size() > 4 && path.substr(path.size() - 4) == ".3mf") {
        DynamicPrintConfig config;
        ConfigSubstitutionContext subst(ForwardCompatibilitySubstitutionRule::EnableSilent);
        En3mfType type = En3mfType::From_Other;
        PlateDataPtrs plates; // the reader wants somewhere to put these, though only the shapes are used
        std::vector<Preset *> presets;
        Semver version;
        m = Model::read_from_archive(path, &config, &subst, type, LoadStrategy::AddDefaultInstances | LoadStrategy::LoadModel, &plates, &presets, &version);
        release_PlateData_list(plates);
        for (Preset *p : presets) delete p;
    } else
        m = Model::read_from_file(path, nullptr, nullptr, LoadStrategy::AddDefaultInstances | LoadStrategy::LoadModel);
    if (m.looks_like_saved_in_meters()) m.convert_from_meters(true);
    else if (m.looks_like_imperial_units()) m.convert_from_imperial_units(true);
    return m;
}

// One printable part: the object with its own first placement (minus the position) baked in, centred and on the bed.
static TriangleMesh part_mesh(const ModelObject &o)
{
    TriangleMesh mesh = o.raw_mesh();
    if (!o.instances.empty()) mesh.transform(o.instances.front()->get_matrix_no_offset(), true);
    BoundingBoxf3 b = mesh.bounding_box();
    mesh.translate(Vec3d(-b.center().x(), -b.center().y(), -b.min.z()).cast<float>());
    return mesh;
}

// Parts used by several calls in a row are read once.
static const TriangleMesh &cached(const std::string &path, size_t part)
{
    static std::string last;
    static std::vector<TriangleMesh> parts;
    if (last != path) {
        parts.clear();
        last.clear();
        for (const ModelObject *o : read(path).objects) parts.push_back(part_mesh(*o));
        last = path;
    }
    return parts.at(part);
}

std::string load(const std::string &request)
{
    std::lock_guard<std::mutex> l(busy);
    json q = json::parse(request), out = {{"parts", json::array()}};
    Model m = read(q["path"]);
    std::ofstream f(q["mesh"].get<std::string>(), std::ios::binary);
    size_t offset = 0;
    for (const ModelObject *o : m.objects) {
        TriangleMesh mesh = part_mesh(*o);
        std::vector<float> v;
        v.reserve(mesh.its.indices.size() * 9);
        for (const auto &t : mesh.its.indices)
            for (int i = 0; i < 3; ++i) { const Vec3f &p = mesh.its.vertices[t[i]]; v.insert(v.end(), {p.x(), p.y(), p.z()}); }
        f.write((const char *) v.data(), v.size() * 4);
        Vec3d s = mesh.bounding_box().size();
        out["parts"].push_back({{"name", o->name}, {"triangles", mesh.its.indices.size()}, {"size", {s.x(), s.y(), s.z()}},
                                {"manifold", its_num_open_edges(mesh.its) == 0}, {"offset", offset}, {"count", v.size() / 3}});
        offset += v.size() / 3;
    }
    if (!f.good()) throw std::runtime_error("cannot write the mesh file");
    return out.dump(-1, ' ', false, json::error_handler_t::replace);
}

std::string orient(const std::string &request)
{
    std::lock_guard<std::mutex> l(busy);
    json q = json::parse(request);
    orientation::OrientMesh item;
    item.mesh = cached(q["path"], q.value("part", 0));
    orientation::OrientMeshs items{item};
    orientation::OrientParams p;
    p.parallel = true;
    p.progressind = [](unsigned, std::string) {};
    p.stopcondition = [] { return false; };
    orientation::orient(items, {}, p);
    const Matrix3d &r = items[0].rotation_matrix;
    json m = json::array();
    for (int i = 0; i < 3; ++i) for (int j = 0; j < 3; ++j) m.push_back(r(i, j));
    return json{{"matrix", m}}.dump();
}

static DynamicPrintConfig config(const json &q)
{
    auto one = [](const std::string &file, Preset::Type type) {
        Preset p(type, "");
        ConfigSubstitutionContext subst(ForwardCompatibilitySubstitutionRule::EnableSilent);
        std::map<std::string, std::string> info;
        std::string why;
        if (p.config.load_from_json(file, subst, true, info, why) != 0) throw std::runtime_error("bad preset: " + why);
        p.config.normalize_fdm();
        p.name = info["name"];
        return p;
    };
    Preset machine = one(q["machine"], Preset::TYPE_PRINTER), process = one(q["process"], Preset::TYPE_PRINT);
    std::vector<Preset> filament{one(q["filament"], Preset::TYPE_FILAMENT)};
    DynamicPrintConfig c = PresetBundle::construct_full_config(machine, process, DynamicPrintConfig(), filament, true, std::nullopt);
    c.normalize_fdm();
    return c;
}

static Model scene(const json &q)
{
    Model m;
    for (const json &i : q["items"]) {
        TriangleMesh mesh = cached(i["path"], i.value("part", 0));
        Matrix3d r = Matrix3d::Identity();
        if (i.contains("matrix")) for (int k = 0; k < 9; ++k) r(k / 3, k % 3) = i["matrix"][k];
        mesh.transform(r, true); // true: a mirrored part is turned the right way out again
        std::string path = i["path"], name = i.value("name", path.substr(path.rfind('/') + 1));
        ModelObject *o = m.add_object(name.c_str(), path.c_str(), std::move(mesh));
        o->add_instance();
        o->ensure_on_bed();
        BoundingBoxf3 b = o->instance_bounding_box(0);
        o->instances[0]->set_offset(o->instances[0]->get_offset() + Vec3d(i.value("x", 0.) - b.center().x(), i.value("y", 0.) - b.center().y(), 0));
    }
    return m;
}

std::string arrange(const std::string &request)
{
    std::lock_guard<std::mutex> l(busy);
    json q = json::parse(request);
    DynamicPrintConfig c = config(q);
    Model m = scene(q);
    std::vector<Vec3d> before;
    ArrangePolygons items, none;
    for (ModelObject *o : m.objects) {
        ArrangePolygon p = get_instance_arrange_poly(o->instances[0], c);
        p.itemid = (int) items.size();
        items.push_back(p);
    }
    ArrangeParams params;
    params.progressind = [](unsigned, std::string) {};
    arrangement::update_arrange_params(params, &c, items);
    arrangement::update_selected_items_inflation(items, &c, params);
    Points bed = arrangement::get_shrink_bedpts(&c, params);
    arrangement::arrange(items, none, bed, params);
    json out = {{"items", json::array()}, {"fits", true}};
    for (size_t i = 0; i < items.size(); ++i) {
        ModelInstance *inst = m.objects[i]->instances[0];
        bool ok = items[i].bed_idx == 0;
        if (ok) inst->apply_arrange_result(items[i].translation.cast<double>(), items[i].rotation);
        else out["fits"] = false;
        BoundingBoxf3 b = m.objects[i]->instance_bounding_box(0);
        out["items"].push_back({{"x", b.center().x()}, {"y", b.center().y()}, {"turn", ok ? items[i].rotation : 0.}, {"fits", ok}});
    }
    return out.dump();
}

// "PRV1", int32 layers, int32 segments; per layer: float z, int32 first, int32 count; per segment: float x1 y1 x2 y2 width role
static size_t write_preview(const GCodeProcessorResult &r, const std::string &file)
{
    struct Layer { float z; int32_t first, count; };
    std::vector<Layer> layers;
    std::vector<float> seg;
    int32_t n = 0;
    for (size_t i = 1; i < r.moves.size(); ++i) {
        const auto &a = r.moves[i - 1], &b = r.moves[i];
        if (b.type != EMoveType::Extrude) continue;
        if (b.extrusion_role == erNone || (a.position - b.position).head<2>().squaredNorm() < 1e-8f) continue;
        float z = b.position.z();
        if (layers.empty() || std::abs(layers.back().z - z) > 0.02f && b.extrusion_role != erCustom && z > layers.back().z) layers.push_back({z, n, 0});
        seg.insert(seg.end(), {a.position.x(), a.position.y(), b.position.x(), b.position.y(), b.width, (float) b.extrusion_role});
        layers.back().count++, n++;
    }
    std::ofstream f(file, std::ios::binary);
    int32_t head[2] = {(int32_t) layers.size(), n};
    f.write("PRV1", 4).write((char *) head, 8).write((char *) layers.data(), layers.size() * sizeof(Layer)).write((char *) seg.data(), seg.size() * 4);
    if (!f.good()) throw std::runtime_error("cannot write the preview file");
    return layers.size();
}

// The app's picture (square, RGBA, top row first) in every size the printer asks for; G-code wants the bottom row first.
static ThumbnailsList thumbnails(const std::vector<unsigned char> &src, int n, const ThumbnailsParams &p)
{
    ThumbnailsList list;
    for (const Vec2d &size : p.sizes) {
        ThumbnailData t;
        int w = (int) size.x(), h = (int) size.y(), side = std::min(w, h);
        t.set(w, h);
        for (int y = 0; y < side; ++y)
            for (int x = 0; x < side; ++x) {
                int x0 = x * n / side, x1 = std::max(x0 + 1, (x + 1) * n / side), y0 = y * n / side, y1 = std::max(y0 + 1, (y + 1) * n / side), sum[4] = {};
                for (int v = y0; v < y1; ++v) for (int u = x0; u < x1; ++u) for (int c = 0; c < 4; ++c) sum[c] += src[(v * n + u) * 4 + c];
                unsigned char *d = &t.pixels[((h - 1 - (y + (h - side) / 2)) * w + x + (w - side) / 2) * 4];
                for (int c = 0; c < 4; ++c) d[c] = sum[c] / ((x1 - x0) * (y1 - y0));
            }
        list.push_back(std::move(t));
    }
    return list;
}

std::string slice(const std::string &request, const Progress &progress)
{
    std::lock_guard<std::mutex> l(busy);
    json q = json::parse(request), warnings = json::array();
    DynamicPrintConfig c = config(q);
    auto invalid = c.validate(true);
    if (!invalid.empty()) throw std::runtime_error(invalid.begin()->first + ": " + invalid.begin()->second);
    Model m = scene(q);

    Print print;
    std::mutex wm;
    auto warn = [&](const std::string &t) { std::lock_guard<std::mutex> g(wm); if (!t.empty() && std::find(warnings.begin(), warnings.end(), t) == warnings.end()) warnings.push_back(t); };
    print.set_status_callback([&](const PrintBase::SlicingStatus &s) {
        if (s.warning_step != -1) warn(s.text);
        else if (!progress(s.percent, s.text)) print.cancel();
    });
    print.apply(m, c);
    print.is_BBL_printer() = c.opt_string("printer_model", true).compare(0, 9, "Bambu Lab") == 0;
    std::vector<StringObjectException> list;
    StringObjectException err = print.validate(&list);
    if (!err.string.empty()) throw std::runtime_error(err.string);
    for (auto &w : list) warn(w.string);
    if (print.empty()) throw std::runtime_error("nothing to print inside the print volume");
    Model::setExtruderParams(c, 1);
    Model::setPrintSpeedTable(c, print.config());
    try {
        print.process();
        std::vector<unsigned char> thumb;
        int n = q.value("thumb_size", 0);
        if (n > 0) {
            std::ifstream f(q["thumb"].get<std::string>(), std::ios::binary);
            thumb.assign(std::istreambuf_iterator<char>(f), {});
            if (thumb.size() != size_t(n) * n * 4) n = 0;
        }
        GCodeProcessorResult r;
        print.export_gcode(q["gcode"], &r, n > 0 ? ThumbnailsGeneratorCallback([&](const ThumbnailsParams &p) { return thumbnails(thumb, n, p); }) : nullptr);
        size_t layers = write_preview(r, q["preview"]);
        const auto &s = print.print_statistics();
        if (r.toolpath_outside) warn("toolpath outside the bed");
        if (!print.get_conflict_string().empty()) warn(print.get_conflict_string());
        return json{{"seconds", r.print_statistics.modes[0].time}, {"grams", s.total_weight}, {"metres", s.total_used_filament / 1000}, {"layers", layers}, {"warnings", warnings}}
            .dump(-1, ' ', false, json::error_handler_t::replace);
    } catch (const CanceledException &) {
        return "{\"cancelled\":true}";
    }
}
} // namespace app
