// Answers for the parts of libslic3r that need libraries we do not ship (see CMakeLists.txt).
#include "libslic3r/libslic3r.h"
#include "libslic3r/Model.hpp"
#include "libslic3r/Format/STEP.hpp"
#include "libslic3r/Format/svg.hpp"
#include "libslic3r/Format/DRC.hpp"
#include "libslic3r/Format/AssimpImport.hpp"
#include "libslic3r/SLA/Hollowing.hpp"
#include "libslic3r/Exception.hpp"
namespace Slic3r {
bool load_step(const char *, Model *, bool &, double, double, bool, ImportStepProgressFn, StepIsUtf8Fn, long &) { return false; }
bool StepPreProcessor::preprocess(const char *, std::string &) { return false; }
bool StepPreProcessor::isUtf8File(const char *) { return true; }
bool StepPreProcessor::isUtf8(const std::string) { return true; }
Step::Step(boost::filesystem::path p, ImportStepProgressFn a, StepIsUtf8Fn b) : m_path(p.string()), m_stepFn(a), m_utf8Fn(b) {}
Step::Step(std::string p, ImportStepProgressFn a, StepIsUtf8Fn b) : m_path(p), m_stepFn(a), m_utf8Fn(b) {}
Step::~Step() {}
Step::Step_Status Step::load() { return Step_Status::LOAD_ERROR; }
Step::Step_Status Step::mesh(Model *, bool &, bool, double, double) { return Step_Status::MESH_ERROR; }
bool load_svg(const char *, Model *, std::string &message) { message = "SVG is not supported"; return false; }
bool load_drc(const char *, Model *, const char *) { return false; }
bool load_assimp_textured_model(const std::string &, TexturedMesh &, std::string *e) { if (e) *e = "not supported"; return false; }
namespace sla { // resin printers only
struct Interior { indexed_triangle_set mesh; };
void InteriorDeleter::operator()(Interior *p) { delete p; }
indexed_triangle_set &get_mesh(Interior &i) { return i.mesh; }
const indexed_triangle_set &get_mesh(const Interior &i) { return i.mesh; }
bool DrainHole::operator==(const DrainHole &o) const { return pos == o.pos && normal == o.normal && radius == o.radius && height == o.height; }
bool DrainHole::is_inside(const Vec3f &) const { return false; }
bool DrainHole::get_intersections(const Vec3f &, const Vec3f &, std::array<std::pair<float, Vec3d>, 2> &) const { return false; }
indexed_triangle_set DrainHole::to_mesh() const { return {}; }
InteriorPtr generate_interior(const TriangleMesh &, const HollowingConfig &, const JobController &) { return {}; }
void hollow_mesh(TriangleMesh &, const HollowingConfig &, int) {}
void hollow_mesh(TriangleMesh &, const Interior &, int) {}
void remove_inside_triangles(TriangleMesh &, const Interior &, const std::vector<bool> &) {}
double get_distance(const Vec3f &, const Interior &) { return 0; }
void cut_drainholes(std::vector<ExPolygons> &, const std::vector<float> &, float, const DrainHoles &, std::function<void(void)>) {}
} // namespace sla
} // namespace Slic3r
