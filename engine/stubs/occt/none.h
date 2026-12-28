#pragma once // Just enough names for libslic3r/Format/STEP.hpp to compile without OpenCASCADE.
struct TopoDS_Shape {};
struct Message_ProgressScope {};
struct Message_ProgressIndicator {
    virtual ~Message_ProgressIndicator() = default;
    virtual bool UserBreak() { return false; }
    virtual void Show(const Message_ProgressScope &, const bool) {}
    double GetPosition() const { return 0; }
};
struct XCAFApp_Application { static XCAFApp_Application *GetApplication() { return nullptr; } };
struct TDocStd_Document {};
struct XCAFDoc_ShapeTool {};
#define Handle(T) T *
