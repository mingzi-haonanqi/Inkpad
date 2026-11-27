// swift-tools-version:5.9
// 砚 Inkpad · iOS Swift Package 定义
//
// 本 Package 声明 GRDB.swift 依赖，供在 macOS 环境下 swift build / swift test
// 验证 DAL 落库层编译与测试。Xcode 工程亦可引用同一依赖。
//
// 注意：本机（Windows）无 Swift 工具链与 Xcode，DAL 代码为源码交付，
// 编译验证需 macOS + Xcode。

import PackageDescription

let package = Package(
    name: "Inkpad",
    platforms: [.iOS(.v15), .macOS(.v12)],
    products: [
        .library(name: "Inkpad", targets: ["Inkpad"]),
    ],
    dependencies: [
        .package(url: "https://github.com/groue/GRDB.swift.git", from: "6.24.0"),
    ],
    targets: [
        .target(
            name: "Inkpad",
            dependencies: [
                .product(name: "GRDB", package: "GRDB.swift"),
            ],
            path: "Inkpad"
        ),
        .testTarget(
            name: "InkpadTests",
            dependencies: ["Inkpad"],
            path: "InkpadTests"
        ),
    ]
)
