// nanosvg is header-only; Bambu compiles its implementation in the GUI library,
// which the Android build leaves out, so provide it here.
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#define NANOSVG_IMPLEMENTATION
#include "nanosvg/nanosvg.h"
