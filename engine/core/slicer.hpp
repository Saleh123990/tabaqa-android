#pragma once // The app's own small interface to OrcaSlicer's engine. Requests and answers are JSON text.
#include <functional>
#include <string>
namespace app {
using Progress = std::function<bool(int percent, const std::string &text)>; // return false to cancel
void init(const std::string &data_dir, const std::string &tmp_dir);
// {"path", "mesh": file to write} -> {"parts": [{"name", "triangles", "size": [x,y,z], "manifold", "offset", "count"}]}
// mesh file: float32 x,y,z for every corner of every triangle; each part centred in X/Y and standing on z = 0
std::string load(const std::string &request);
// {"path", "part"} -> {"matrix": [9 numbers, row by row]}: the turn OrcaSlicer thinks prints best
std::string orient(const std::string &request);
// {"items": as in slice, presets as in slice} -> {"items": [{"x", "y", "turn"}], "fits"}
std::string arrange(const std::string &request);
// {"machine", "process", "filament": preset files, "items": [{"path", "part", "matrix", "x", "y"}], "gcode", "preview", "thumb", "thumb_size"}
// -> {"seconds", "grams", "metres", "layers", "warnings": [...]}   preview file: see write_preview
std::string slice(const std::string &request, const Progress &progress);
}
