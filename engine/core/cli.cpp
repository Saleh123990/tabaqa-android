// engine-cli load|orient|arrange|slice request.json   (tests)
#include <fstream>
#include <iostream>
#include <iterator>
#include "slicer.hpp"
int main(int n, char **a)
{
    std::ifstream f(a[2]);
    std::string q(std::istreambuf_iterator<char>(f), {}), c = a[1];
    app::init("/data/local/tmp", "/data/local/tmp");
    try {
        std::cout << (c == "load" ? app::load(q) : c == "orient" ? app::orient(q) : c == "arrange" ? app::arrange(q) :
                      app::slice(q, [](int p, const std::string &t) { std::cerr << p << "% " << t << "\n"; return true; })) << std::endl;
    } catch (const std::exception &e) { std::cout << "ERROR " << e.what() << std::endl; return 1; }
}
