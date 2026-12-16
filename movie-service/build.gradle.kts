// movie-service: Boot 2.3 / Hoxton / Java 11 (стадия B1 — только сборка).

plugins {
    id("org.openapi.generator") version "7.10.0"
}

val jaxbCodegen by configurations.creating
val soapSchemaFile = layout.buildDirectory.file("generated/soap/movie.xsd")
val soapDtoSources = layout.buildDirectory.dir("generated/soap-java")

dependencies {
    jaxbCodegen("org.glassfish.jaxb:jaxb-xjc:2.3.8")
    implementation("org.glassfish.jaxb:jaxb-runtime:2.3.8")
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-web-services")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.cloud:spring-cloud-starter-consul-config")
    // В Hoxton bootstrap-контекст уже в spring-cloud-context — доп. стартер не нужен.
    implementation("org.springframework.cloud:spring-cloud-starter-consul-discovery")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.mapstruct:mapstruct:1.6.3")
    compileOnly("org.projectlombok:lombok")
    annotationProcessor("org.projectlombok:lombok")
    annotationProcessor("org.mapstruct:mapstruct-processor:1.6.3")
    testCompileOnly("org.projectlombok:lombok")
    testAnnotationProcessor("org.projectlombok:lombok")
    runtimeOnly("org.postgresql:postgresql")
    runtimeOnly("com.h2database:h2")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
}


openApiGenerate {
    generatorName.set("spring")
    inputSpec.set("$rootDir/openapi/movie-service.yaml")
    outputDir.set("$buildDir/generated")
    apiPackage.set("ru.itmo.soa.movie.api")
    modelPackage.set("ru.itmo.soa.movie.dto")
    configOptions.set(mapOf(
        "interfaceOnly" to "true",
        "useTags" to "true",
        "useSpringBoot3" to "false",
        "useBeanValidation" to "true",
        "openApiNullable" to "false",
        "generateApiTests" to "false",
        "generateModelTests" to "false",
        "generateApiDocumentation" to "false",
        "generateModelDocumentation" to "false",
        "documentationProvider" to "none",
        "library" to "spring-boot"
    ))
    validateSpec.set(false)
    skipValidateSpec.set(true)
    typeMappings.set(mapOf(
        "OffsetDateTime" to "java.time.LocalDate",
        "LocalDateTime" to "java.time.LocalDate",
        "LocalDate" to "java.time.LocalDate",
        "Date" to "java.time.LocalDate"
    ))
}

val extractSoapSchema by tasks.registering {
    val wsdlFile = layout.projectDirectory.file("src/main/resources/wsdl/movie.wsdl")
    outputs.file(soapSchemaFile)
    doLast {
        val document = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(wsdlFile.asFile)
        val schemaNode = document.getElementsByTagNameNS("http://www.w3.org/2001/XMLSchema", "schema").item(0)
        require(schemaNode != null) { "WSDL has no embedded XML Schema" }
        val schema = schemaNode as org.w3c.dom.Element
        val targetNamespace = schema.getAttribute("targetNamespace")
        schema.setAttributeNS("http://www.w3.org/2000/xmlns/", "xmlns:xsd", "http://www.w3.org/2001/XMLSchema")
        schema.setAttributeNS("http://www.w3.org/2000/xmlns/", "xmlns:tns", targetNamespace)
        val output = soapSchemaFile.get().asFile
        output.parentFile.mkdirs()
        val transformer = javax.xml.transform.TransformerFactory.newInstance().newTransformer()
        transformer.transform(javax.xml.transform.dom.DOMSource(schema), javax.xml.transform.stream.StreamResult(output))
    }
}

val generateSoapDtos by tasks.registering(JavaExec::class) {
    dependsOn(extractSoapSchema)
    classpath = jaxbCodegen
    mainClass.set("com.sun.tools.xjc.XJCFacade")
    doFirst { soapDtoSources.get().asFile.mkdirs() }
    args("-d", soapDtoSources.get().asFile.absolutePath,
         "-p", "ru.itmo.soa.movie.soap.dto", soapSchemaFile.get().asFile.absolutePath)
    outputs.dir(soapDtoSources)
}

sourceSets {
    main {
        java.srcDir("$buildDir/generated/src/main/java")
        java.srcDir(soapDtoSources)
    }
}

tasks.named("compileJava") {
    dependsOn("openApiGenerate", generateSoapDtos)
}
