#include "server_model.h"

ServerModel::ServerModel(QObject *parent)
    : QAbstractListModel(parent)
{
}

int ServerModel::rowCount(const QModelIndex &parent) const
{
    return parent.isValid() ? 0 : profiles_.size();
}

QVariant ServerModel::data(const QModelIndex &index, int role) const
{
    if (!index.isValid() || index.row() < 0 || index.row() >= profiles_.size()) {
        return {};
    }

    const QJsonObject profile = profiles_.at(index.row());
    const QString name = profile.value(QStringLiteral("name")).toString();
    const QString server = profile.value(QStringLiteral("server")).toString();
    const QString protocol = profile.value(QStringLiteral("protocol")).toString().toUpper();
    const int port = profile.value(QStringLiteral("port")).toInt();

    switch (role) {
    case Qt::DisplayRole:
        return QStringLiteral("%1\n%2:%3  ·  %4")
            .arg(name.isEmpty() ? server : name)
            .arg(server)
            .arg(port)
            .arg(protocol);
    case ProfileIdRole:
        return profile.value(QStringLiteral("id")).toString();
    case NameRole:
        return name;
    case ServerRole:
        return server;
    case PortRole:
        return port;
    case ProtocolRole:
        return protocol;
    case SecurityRole:
        return profile.value(QStringLiteral("security")).toString();
    default:
        return {};
    }
}

QHash<int, QByteArray> ServerModel::roleNames() const
{
    return {
        {ProfileIdRole, QByteArrayLiteral("profileId")},
        {NameRole, QByteArrayLiteral("name")},
        {ServerRole, QByteArrayLiteral("server")},
        {PortRole, QByteArrayLiteral("port")},
        {ProtocolRole, QByteArrayLiteral("protocol")},
        {SecurityRole, QByteArrayLiteral("security")}
    };
}

void ServerModel::setProfiles(const QJsonArray &profiles)
{
    beginResetModel();
    profiles_.clear();
    profiles_.reserve(profiles.size());
    for (const QJsonValue &value : profiles) {
        if (value.isObject()) {
            profiles_.append(value.toObject());
        }
    }
    endResetModel();
}

QJsonObject ServerModel::profileAt(int row) const
{
    if (row < 0 || row >= profiles_.size()) {
        return {};
    }
    return profiles_.at(row);
}
