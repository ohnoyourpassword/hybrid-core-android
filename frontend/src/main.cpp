#include "main_window.h"

#include <QApplication>
#include <QFont>
#include <QSettings>

int main(int argc, char *argv[])
{
    QApplication app(argc, argv);
    QApplication::setApplicationName(QStringLiteral("Hybrid Core"));
    QApplication::setOrganizationName(QStringLiteral("HybridCore"));
    QApplication::setApplicationVersion(QStringLiteral("0.2.0"));

    QFont font(QStringLiteral("Segoe UI"));
    font.setPointSize(10);
    app.setFont(font);

    MainWindow window;
    window.show();
    return app.exec();
}
