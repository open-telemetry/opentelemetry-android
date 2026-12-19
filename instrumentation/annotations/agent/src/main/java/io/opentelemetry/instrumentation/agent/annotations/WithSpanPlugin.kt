/*
 * Copyright The OpenTelemetry Authors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.instrumentation.agent.annotations

import io.opentelemetry.instrumentation.annotations.WithSpan
import net.bytebuddy.asm.Advice
import net.bytebuddy.build.AndroidDescriptor
import net.bytebuddy.build.Plugin
import net.bytebuddy.description.method.MethodDescription
import net.bytebuddy.description.type.TypeDescription
import net.bytebuddy.dynamic.ClassFileLocator
import net.bytebuddy.dynamic.DynamicType
import net.bytebuddy.matcher.ElementMatchers
import kotlin.coroutines.Continuation

internal class WithSpanPlugin(
    private val androidDescriptor: AndroidDescriptor,
) : Plugin {
    override fun matches(target: TypeDescription): Boolean =
        androidDescriptor.getTypeScope(target) == AndroidDescriptor.TypeScope.LOCAL &&
            target.declaredMethods.any { it.declaredAnnotations.isAnnotationPresent(WithSpan::class.java) }

    override fun apply(
        builder: DynamicType.Builder<*>,
        typeDescription: TypeDescription,
        classFileLocator: ClassFileLocator,
    ): DynamicType.Builder<*> {
        var result = builder
        for (method in typeDescription.declaredMethods) {
            val annotation = method.withSpan() ?: continue
            val name = annotation.value.ifEmpty { "${typeDescription.simpleName}.${method.name}" }
            val advice =
                Advice
                    .withCustomMapping()
                    .bind(WithSpanAdvice.Name::class.java, name)
                    .bind(WithSpanAdvice.Kind::class.java, annotation.kind)
                    .bind(WithSpanAdvice.InheritContext::class.java, annotation.inheritContext)
                    .to(WithSpanAdvice::class.java)
            result = result.visit(advice.on(ElementMatchers.`is`(method)))
        }
        return result
    }

    private fun MethodDescription.withSpan(): WithSpan? {
        if (!isMethod || isSynthetic) return null
        if (isAbstract || isNative) return null
        val annotation = declaredAnnotations.ofType(WithSpan::class.java) ?: return null
        return if (isSuspend()) null else annotation.load()
    }

    // A suspend method can return before the operation has actually finished.
    private fun MethodDescription.isSuspend(): Boolean =
        returnType.asErasure().represents(Any::class.java) &&
            parameters
                .lastOrNull()
                ?.type
                ?.asErasure()
                ?.represents(Continuation::class.java) == true

    override fun close() {}
}
