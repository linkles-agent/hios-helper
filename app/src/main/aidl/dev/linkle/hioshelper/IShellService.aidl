package dev.linkle.hioshelper;

interface IShellService {
    // Reserved by Shizuku: called when the user service should stop.
    void destroy() = 16777114;

    // Runs `sh -c cmd` as the shell user. Returns "<exit code>\n<stdout+stderr>".
    String run(String cmd) = 1;
}
