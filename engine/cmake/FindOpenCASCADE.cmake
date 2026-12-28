# left out: STEP and SVG import. stubs/occt has the few names Format/STEP.hpp mentions.
foreach(t TKDESTEP TKDE TKXCAF TKXSBase TKVCAF TKCAF TKLCAF TKCDF TKV3d TKService TKMesh TKBO TKPrim TKHLR TKShHealing TKTopAlgo TKGeomAlgo TKBRep TKGeomBase TKG3d TKG2d TKMath TKernel)
    add_library(${t} INTERFACE IMPORTED GLOBAL)
endforeach()
set(OpenCASCADE_INCLUDE_DIR ${CMAKE_CURRENT_LIST_DIR}/../stubs/occt)
set(OpenCASCADE_LIBRARIES "")
set(OpenCASCADE_FOUND TRUE)
